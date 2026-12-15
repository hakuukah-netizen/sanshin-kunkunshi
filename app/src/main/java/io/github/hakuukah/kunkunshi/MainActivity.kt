package io.github.hakuukah.kunkunshi

import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.hakuukah.kunkunshi.audio.ListeningService
import io.github.hakuukah.kunkunshi.ui.AboutScreen
import io.github.hakuukah.kunkunshi.ui.AppTheme
import io.github.hakuukah.kunkunshi.ui.EditorScreen
import io.github.hakuukah.kunkunshi.ui.HomeScreen
import io.github.hakuukah.kunkunshi.ui.ListenScreen
import io.github.hakuukah.kunkunshi.ui.PipContent
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val inPip = mutableStateOf(false)
    private val pipListener = Consumer<PictureInPictureModeChangedInfo> { inPip.value = it.isInPictureInPictureMode }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 小窓のまま作り直されたとき（ダークモード切替など）も、小窓の表示を続ける
        inPip.value = isInPictureInPictureMode
        addOnPictureInPictureModeChangedListener(pipListener)
        val pipSupported = pipSupported()
        val onEnterPip: (() -> Unit)? = if (pipSupported) ({ enterPip() }) else null
        // 聞き取り中は、ホームボタンなどでアプリを離れると自動で小窓になる（Android 12 以降）
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.map { it.listening }.distinctUntilChanged().collect { listening ->
                    if (pipSupported) runCatching { setPictureInPictureParams(pipParams(listening)) }
                }
            }
        }
        setContent {
            AppTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val pip by inPip
                BackHandler(enabled = state.screen != Screen.Home && !pip) { vm.back() }
                // 小窓のときも下の画面は残す（許可の確認などの途中結果を失わないため）
                Box(Modifier.fillMaxSize()) {
                    when (state.screen) {
                        Screen.Home -> HomeScreen(state, vm)
                        Screen.Listen -> ListenScreen(state, vm, onEnterPip = onEnterPip)
                        Screen.About -> AboutScreen(vm)
                        is Screen.Editor -> EditorScreen(state, vm)
                    }
                    if (pip) PipContent(state, vm)
                }
            }
        }
    }

    override fun onDestroy() {
        removeOnPictureInPictureModeChangedListener(pipListener)
        super.onDestroy()
    }

    /** Android 11 以前は自動で小窓にならないので、アプリを離れるときに小窓にする。 */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && vm.state.value.listening && pipSupported()) enterPip()
    }

    private fun enterPip() {
        if (!pipSupported()) return
        runCatching { enterPictureInPictureMode(pipParams(vm.state.value.listening)) }
    }

    private fun pipSupported(): Boolean = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun pipParams(listening: Boolean): PictureInPictureParams {
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (listening) {
            b.setActions(
                listOf(
                    RemoteAction(
                        Icon.createWithResource(this, R.drawable.ic_stat_listening),
                        "止める", "止めて工工四にする",
                        ListeningService.stopIntent(this),
                    ),
                ),
            )
        } else {
            b.setActions(emptyList())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setAutoEnterEnabled(listening)
        return b.build()
    }
}
