package io.github.hakuukah.kunkunshi.eval

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.abs

private const val HELP = """
三線工工四アプリの精度評価

  ./gradlew :eval:run --args="[オプション]"

  --set synth,mutech,local   評価する集まり（既定 synth）
  --methods current,yin      比べる方式（既定 current）。--list で一覧
  --conditions clean,band    synth の条件（既定 すべて: ${'$'}{Datasets.CONDITIONS}）
  --only 文字列               id にこの文字列を含む項目だけ
  --max-sec 60               mutech の曲は頭からこの秒数だけ使う（既定 60）
  --oracle-tempo             正解のテンポと拍の位置を渡す（音の高さの精度だけを見る）
  --out eval/out             結果の保存先（report.md と items.tsv）
  --dump-wav                 使った音を eval/out/wav に書き出す（耳で確かめる用）
  --threads N                同時に処理する数（既定 CPU の数、最大 4）。処理秒は同時処理の影響を受けるので、速さを比べるときは 1
  --list                     方式の一覧
"""

fun main(args: Array<String>) {
    val opts = parseArgs(args)
    if ("help" in opts) { println(HELP); return }
    if ("list" in opts) {
        Methods.all.forEach { println("${it.id.padEnd(16)} ${it.description}") }
        return
    }
    val root = File(".").absoluteFile
    val sets = (opts["set"] ?: "synth").split(",")
    val methods = (opts["methods"] ?: "current").split(",").map { Methods.byId(it.trim()) }
    val conditions = opts["conditions"]?.split(",")?.map { it.trim() } ?: Datasets.CONDITIONS
    conditions.firstOrNull { it !in Datasets.CONDITIONS }?.let { error("条件 '$it' はない。使えるもの: ${Datasets.CONDITIONS}") }
    val maxSec = opts["max-sec"]?.toDouble() ?: 60.0
    val oracle = "oracle-tempo" in opts
    val out = File(root, opts["out"] ?: "eval/out")
    val only = opts["only"]
    val threads = opts["threads"]?.toInt() ?: minOf(4, Runtime.getRuntime().availableProcessors())

    val items = sets.flatMap { Datasets.load(it.trim(), root, maxSec, conditions) }
        .filter { only == null || it.id.contains(only) }
    if (items.isEmpty()) { System.err.println("評価する音源がない"); return }
    println("音源 ${items.size} 件 × 方式 ${methods.size} 個（${methods.joinToString { it.id }}）${if (oracle) "、テンポは正解を使う" else ""}")

    val pool = Executors.newFixedThreadPool(threads)
    val futures: List<Future<List<ItemResult>>> = items.map { item ->
        pool.submit<List<ItemResult>> {
          try {
            val audio = item.audio()
            if ("dump-wav" in opts) Wav.write(File(out, "wav/${item.id.replace('/', '_')}.wav"), audio)
            val ref = item.reference
            val options = if (oracle && ref.bpm != null && ref.firstBeatSec != null) {
                item.options.copy(bpm = ref.bpm, firstBeatSec = ref.firstBeatSec)
            } else item.options
            methods.map { m ->
                val t0 = System.nanoTime()
                val t = m.transcribe(audio, options)
                val sec = (System.nanoTime() - t0) / 1e9
                Metrics.evaluate(item, m.id, t, sec).also { r ->
                    synchronized(System.out) { println("  ${fmtRow(r)}") }
                }
            }
          } catch (e: Exception) {
            // 1件の失敗で全体を止めない
            synchronized(System.out) { System.err.println("  失敗: ${item.id}: $e") }
            emptyList()
          }
        }
    }
    val results = try { futures.flatMap { it.get() } } finally { pool.shutdown() }

    val report = Report.markdown(results, items, methods.map { it.id }, oracle)
    out.mkdirs()
    File(out, "report.md").writeText(report)
    File(out, "items.tsv").writeText(Report.tsv(results))
    println()
    println(report)
    println("保存: ${File(out, "report.md").relativeTo(root)}、${File(out, "items.tsv").relativeTo(root)}")
}

private fun fmtRow(r: ItemResult) =
    "${r.method.padEnd(14)} ${r.id.padEnd(40)} 音F=${f(r.noteF)} 譜面F=${f(r.scoreF)} 文字=${f(r.kks)} 文字○=${f(r.kksRest)} 合=${r.rootOk?.let { if (it) "○" else "×" } ?: "-"} テンポ比=${r.tempoRatio?.let { "%.2f".format(it) } ?: "-"}"

internal fun f(x: Double?) = x?.let { "%.2f".format(it) } ?: "-"

private fun parseArgs(args: Array<String>): Map<String, String> {
    val m = LinkedHashMap<String, String>()
    var i = 0
    while (i < args.size) {
        val a = args[i]
        require(a.startsWith("--")) { "オプションは -- で始める: $a\n$HELP" }
        val key = a.removePrefix("--")
        if (i + 1 < args.size && !args[i + 1].startsWith("--")) { m[key] = args[i + 1]; i += 2 } else { m[key] = ""; i++ }
    }
    return m
}

object Report {
    private data class Agg(val n: Int, val noteF: Double?, val scoreF: Double?, val kks: Double?, val kksRest: Double?, val root: Double?, val tempo: Double?, val tempo2: Double?, val sec: Double)

    private fun agg(rs: List<ItemResult>): Agg {
        fun mean(xs: List<Double?>) = xs.filterNotNull().takeIf { it.isNotEmpty() }?.average()
        return Agg(
            rs.size, mean(rs.map { it.noteF }), mean(rs.map { it.scoreF }), mean(rs.map { it.kks }), mean(rs.map { it.kksRest }),
            mean(rs.map { r -> r.rootOk?.let { if (it) 1.0 else 0.0 } }),
            mean(rs.map { r -> r.tempoRatio?.let { if (abs(it - 1) < 0.05) 1.0 else 0.0 } }),
            mean(rs.map { r -> r.tempoRatio?.let { if (abs(it - 2) < 0.1 || abs(it - 0.5) < 0.025) 1.0 else 0.0 } }),
            rs.sumOf { it.seconds },
        )
    }

    fun markdown(results: List<ItemResult>, items: List<EvalItem>, methods: List<String>, oracle: Boolean): String {
        val group = items.associate { it.id to "${it.set}/${it.condition}" }
        val sb = StringBuilder()
        sb.appendLine("# 評価結果${if (oracle) "（テンポは正解を使用）" else ""}")
        sb.appendLine()
        sb.appendLine("音F = 検出した音の一致、譜面F = 工工四を音に戻した一致、文字 = 工工四の文字の並びの一致（○ を除く）、文字○ = ○ も含めた並び、合 = 合の高さが正しい割合、テンポ = ±5% 以内の割合、倍半 = 倍か半分で取った割合（工工四のマスの数が倍・半分になる）。どれも 0〜1 で大きいほど良い。")
        sb.appendLine()
        sb.appendLine("| 集まり/条件 | 件数 | 方式 | 音F | 譜面F | 文字 | 文字○ | 合 | テンポ | 倍半 | 処理秒 |")
        sb.appendLine("|---|---|---|---|---|---|---|---|---|---|---|")
        val groups = items.map { group.getValue(it.id) }.distinct()
        val rows = groups.map { g -> g to results.filter { group[it.id] == g } } + listOf("全体" to results)
        for ((g, rs) in rows) {
            for (m in methods) {
                val a = agg(rs.filter { it.method == m })
                sb.appendLine("| $g | ${a.n} | $m | ${f(a.noteF)} | ${f(a.scoreF)} | ${f(a.kks)} | ${f(a.kksRest)} | ${f(a.root)} | ${f(a.tempo)} | ${f(a.tempo2)} | ${"%.1f".format(a.sec)} |")
            }
        }
        return sb.toString()
    }

    fun tsv(results: List<ItemResult>): String {
        val sb = StringBuilder("id\tmethod\tnoteF\tscoreF\tkks\tkksRest\trootOk\ttempoRatio\tshift\tseconds\n")
        for (r in results.sortedWith(compareBy({ it.id }, { it.method }))) {
            sb.append(listOf(r.id, r.method, f(r.noteF), f(r.scoreF), f(r.kks), f(r.kksRest), r.rootOk?.toString() ?: "-",
                r.tempoRatio?.let { "%.3f".format(it) } ?: "-", r.shift?.toString() ?: "-", "%.2f".format(r.seconds)).joinToString("\t")).append('\n')
        }
        return sb.toString()
    }
}
