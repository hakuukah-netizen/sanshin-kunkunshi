#!/usr/bin/env bash
# 音楽研究所（mu-tech）の沖縄民謡の MIDI と音源を eval/cache/mutech/ に取ってくる。
#
# 規約（https://www.mu-tech.org/Traditional/TermsOfService.html）では、データや編集したデータを
# 音素材として配布するのは禁止。そのため音源もそこから作った正解も、リポジトリには入れない（.gitignore 済み）。
# 評価のために手元で使うだけにする。
#
# 使い方: eval/fetch_mutech.sh [ページ名 ...]
#   ページ名は https://www.mu-tech.org/Traditional/<ページ名>.html の部分。省略すると下の既定の曲。
# 必要なもの: curl、ffmpeg
set -euo pipefail
cd "$(dirname "$0")"
DEFAULT=(Tensagu_No_Hana Asadoya_Yunta TanChaMe ToshinDoi Akatasundounchi HananuKajimaya Kurudando Ayagu JinJin Toubararma)
if (( $# )); then PAGES=("$@"); else PAGES=("${DEFAULT[@]}"); fi
OUT=cache/mutech
UA="kunkunshi-eval/1.0"
for page in "${PAGES[@]}"; do
  if [[ ! "$page" =~ ^[A-Za-z0-9_]+$ ]]; then echo "ページ名は英数字と _ だけ: $page"; continue; fi
  dir="$OUT/$page"
  # source.txt は最後に書くので、これがあれば全部そろっている
  if [[ -f "$dir/source.txt" ]]; then echo "取得済み: $page"; continue; fi
  mkdir -p "$dir"
  html=$(curl -fsSL -A "$UA" "https://www.mu-tech.org/Traditional/$page.html" || true)
  mid=$(grep -o 'http://www.mu-tech.co.jp/midi/traditional/[^"]*_Okinawa\.mid' <<<"$html" | head -1 || true)
  vocal=$(grep -o 'http://www.mu-tech.co.jp/midi/traditional/vocal/[^"]*\.mp3' <<<"$html" | head -1 || true)
  if [[ -z "$mid" ]]; then echo "沖縄アレンジの MIDI が見つからない: $page"; rmdir "$dir" 2>/dev/null || true; continue; fi
  echo "取得: $page"
  curl -fsSL -A "$UA" -o "$dir/okinawa.mid.part" "$mid" && mv "$dir/okinawa.mid.part" "$dir/okinawa.mid"
  sleep 1
  if curl -fsSL -A "$UA" -o "$dir/okinawa.mp3" "${mid%.mid}.mp3"; then
    ffmpeg -v error -y -i "$dir/okinawa.mp3" -ac 1 -ar 16000 -f wav "$dir/okinawa.wav.part" && mv "$dir/okinawa.wav.part" "$dir/okinawa.wav" && rm "$dir/okinawa.mp3"
  fi
  sleep 1
  if [[ -n "$vocal" ]] && curl -fsSL -A "$UA" -o "$dir/vocal.mp3" "$vocal"; then
    ffmpeg -v error -y -i "$dir/vocal.mp3" -ac 1 -ar 16000 -f wav "$dir/vocal.wav.part" && mv "$dir/vocal.wav.part" "$dir/vocal.wav" && rm "$dir/vocal.mp3"
  fi
  echo "$page.html" > "$dir/source.txt"
  sleep 1
done
echo "完了: $OUT"
