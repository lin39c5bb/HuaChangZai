package cn.huachangzai.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import cn.huachangzai.app.ui.HuaChangZaiHome
import cn.huachangzai.app.ui.HuaChangZaiSettings
import cn.huachangzai.app.ui.ActionConfirmation
import cn.huachangzai.app.ui.CallScreen
import cn.huachangzai.app.ui.CallArchive
import java.io.File

class MainActivity : ComponentActivity() {
    private val model by lazy {
        ViewModelProvider(application as VoiceApplication, ViewModelProvider.AndroidViewModelFactory(application))[ConversationViewModel::class.java]
    }
    private var pendingPhoto: File? = null

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) model.toggleRecording() else model.missingMicrophone()
    }

    private val callPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCall() else model.missingMicrophone()
    }

    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.startCall()
    }

    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val photo = pendingPhoto
        pendingPhoto = null
        model.cameraClosed()
        if (photo != null && success && photo.length() > 0L) {
            model.sendPhoto(photo)
        } else {
            photo?.delete()
            if (success) model.cameraFailed()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingPhoto = savedInstanceState?.getString("camera_path")?.let(::File)
        if (pendingPhoto != null) model.cameraOpened()
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        val screens = rememberSaveableStateHolder()
                        val phase = model.callPhase
                        val archive = model.archive
                        if (phase != null) {
                            BackHandler { model.hangUp() }
                            CallScreen(phase, model::callControl, model::hangUp)
                        } else if (archive != null) {
                            BackHandler { model.closeCall() }
                            CallArchive(archive, model.home.busy, model::closeCall, model::replay)
                        } else if (model.showSettings) {
                            BackHandler { model.closeSettings() }
                            HuaChangZaiSettings(model.settingFields, model::saveSettings, model::closeSettings,
                                model.debug, busy = model.home.busy, error = model.settingsError ?: model.serviceError)
                        } else {
                            screens.SaveableStateProvider("home") {
                                HuaChangZaiHome(model.home, ::toggleRecording, ::startCall, ::openCamera, model::replay,
                                    model::retry, model::openSettings, model::sendText, model::openCall)
                                model.confirmation?.let { prompt ->
                                    if (!model.home.busy) ActionConfirmation(prompt) { accept ->
                                        model.decideAction(this@MainActivity, accept)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        model.setForeground(true)
    }

    override fun onStop() {
        model.setForeground(false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("camera_path", pendingPhoto?.absolutePath)
        super.onSaveInstanceState(outState)
    }

    private fun startCall() {
        if (model.home.recording || !model.prepareInput()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (model.backgroundEnabled && android.os.Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else model.startCall()
        } else {
            callPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun toggleRecording() {
        if (!model.prepareInput()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            model.toggleRecording()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun openCamera() {
        if (pendingPhoto != null || model.home.recording || !model.prepareInput()) return
        var photo: File? = null
        try {
            val directory = File(filesDir, "media/photos").apply { mkdirs() }
            val output = File.createTempFile("photo-", ".jpg", directory)
            photo = output
            val uri = FileProvider.getUriForFile(this, "$packageName.camera", output)
            pendingPhoto = output
            model.cameraOpened()
            camera.launch(uri)
        } catch (_: Exception) {
            pendingPhoto = null
            photo?.delete()
            model.cameraClosed()
            model.cameraFailed()
        }
    }
}
