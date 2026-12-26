package com.quizhelper.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import java.io.ByteArrayOutputStream
import android.media.*
import android.os.Bundle
import android.os.SystemClock
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger
import java.net.SocketTimeoutException
import java.io.IOException
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var root: LinearLayout
    private lateinit var settingsPanel: ScrollView
    private lateinit var settingsBody: LinearLayout
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var answer: TextView
    private lateinit var capture: Button
    private lateinit var repeat: Button
    private lateinit var key: EditText
    private lateinit var routerKey: EditText
    private lateinit var routerModel: EditText
    private lateinit var geminiEnabled: CheckBox
    private lateinit var routerEnabled: CheckBox
    private lateinit var extraEnabled: CheckBox
    private lateinit var extraKey: EditText
    private lateinit var extraModel: EditText
    private lateinit var extraUrl: EditText
    private data class Provider(val name: String, val key: String, val model: String, val endpoint: String, val gemini: Boolean = false, val backup: String = "")
    private lateinit var previous: Button
    private lateinit var next: Button
    private val pages = mutableListOf<File>()
    private var readingPass = 0
    private var volumeUpAt = 0L
    private var volumeUpHeld = false
    private var batchSent = false
    private var volumeDownAt = 0L
    private var volumeDownHeld = false
    private var lastTapAt = 0L
    private lateinit var waitSeconds: EditText
    private lateinit var beepOn: CheckBox
    private lateinit var vibrateOn: CheckBox
    private lateinit var geminiModel: EditText
    private lateinit var geminiBackup: EditText
    private lateinit var fitLarge: CheckBox
    private lateinit var readTwice: CheckBox
    private var answerIndex = 0
    private var autoAdvance = true
    private val engines = Executors.newFixedThreadPool(3)
    private val connections = java.util.concurrent.ConcurrentHashMap.newKeySet<HttpURLConnection>()
    private lateinit var start: Button
    private var camera: ImageCapture? = null
    private var active = false
    private var busy = false
    @Volatile private var generation = 0
    private var last = ""
    private var speechId = 0
    private var speechToken = ""
    private var speechGeneration = 0
    private var tts: TextToSpeech? = null
    private var speechReady = false
    private val worker = Executors.newSingleThreadExecutor()
    private val audioWorker = Executors.newSingleThreadExecutor()
    private val deadlines = Executors.newSingleThreadScheduledExecutor()
    private var request: Future<*>? = null
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var track: AudioTrack? = null
    private val batchFile get() = File(filesDir, "last-batch.txt")
    private val photoFile get() = File(filesDir, "pending-page.jpg")
    private lateinit var retry: Button
    private lateinit var cancel: Button
    private lateinit var clear: Button
    private var routeListener: AudioRouting.OnRoutingChangedListener? = null
    private var speechDeviceId = -1

    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val deviceListener = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            if (removedDevices.any { headphones(it) }) runOnUiThread { stopAudio(); if (active) status.text = "Headphones disconnected; audio stopped" }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,32,24,24) }
        setContentView(root)
        root.addView(TextView(this).apply { text = "Quiz Assistant"; textSize = 26f })
        settingsBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        settingsPanel = ScrollView(this).apply { addView(settingsBody) }
        root.addView(settingsPanel, LinearLayout.LayoutParams(-1, 0, 1f))
        geminiEnabled = CheckBox(this).apply { text = "Enable Gemini"; isChecked = true }; settingsBody.addView(geminiEnabled)
        key = EditText(this).apply { hint = "Gemini API key"; inputType = 129; setSingleLine(true) }
        settingsBody.addView(key)
        geminiModel = EditText(this).apply { hint = "Gemini model"; setSingleLine(true) }; settingsBody.addView(geminiModel)
        geminiBackup = EditText(this).apply { hint = "Gemini backup model (optional)"; setSingleLine(true) }; settingsBody.addView(geminiBackup)
        routerEnabled = CheckBox(this).apply { text = "Enable OpenRouter"; isChecked = true }; settingsBody.addView(routerEnabled)
        routerKey = EditText(this).apply { hint = "OpenRouter API key"; inputType = 129; setSingleLine(true) }; settingsBody.addView(routerKey)
        routerModel = EditText(this).apply { hint = "OpenRouter model ID"; setText("openrouter/free"); setSingleLine(true) }; settingsBody.addView(routerModel)
        extraEnabled = CheckBox(this).apply { text = "Enable optional compatible API"; isChecked = false }; settingsBody.addView(extraEnabled)
        extraUrl = EditText(this).apply { hint = "HTTPS chat completions URL"; setSingleLine(true) }; settingsBody.addView(extraUrl)
        extraKey = EditText(this).apply { hint = "Compatible API key"; inputType = 129; setSingleLine(true) }; settingsBody.addView(extraKey)
        extraModel = EditText(this).apply { hint = "Vision model ID"; setSingleLine(true) }; settingsBody.addView(extraModel)
        fitLarge = CheckBox(this).apply { text = "Shrink large batches to fit (a single page stays original)"; isChecked = true }; settingsBody.addView(fitLarge)
        readTwice = CheckBox(this).apply { text = "Read answers twice"; isChecked = false }; settingsBody.addView(readTwice)
        beepOn = CheckBox(this).apply { text = "Beep in headphones (captured / ready / failed)"; isChecked = true }; settingsBody.addView(beepOn)
        vibrateOn = CheckBox(this).apply { text = "Vibrate (can be heard on a desk)"; isChecked = false }; settingsBody.addView(vibrateOn)
        waitSeconds = EditText(this).apply { hint = "Wait per attempt, seconds (default 30)"; inputType = android.text.InputType.TYPE_CLASS_NUMBER; setSingleLine(true) }; settingsBody.addView(waitSeconds)
        val prefs = getSharedPreferences("provider-settings", MODE_PRIVATE)
        geminiEnabled.isChecked = prefs.getBoolean("gemini", true)
        routerEnabled.isChecked = prefs.getBoolean("router", true)
        extraEnabled.isChecked = prefs.getBoolean("extra", false)
        routerModel.setText(prefs.getString("routerModel", "openrouter/free"))
        extraModel.setText(prefs.getString("extraModel", ""))
        extraUrl.setText(prefs.getString("extraUrl", ""))
        geminiModel.setText(prefs.getString("geminiModel", "gemini-2.5-flash"))
        geminiBackup.setText(prefs.getString("geminiBackup", "gemini-2.5-flash-lite"))
        fitLarge.isChecked = prefs.getBoolean("fit", true)
        readTwice.isChecked = prefs.getBoolean("twice", false)
        beepOn.isChecked = prefs.getBoolean("beep", true)
        vibrateOn.isChecked = prefs.getBoolean("vibrate", false)
        waitSeconds.setText(prefs.getString("wait", "30"))
        start = Button(this).apply { text = "Start round"; setOnClickListener { begin() } }; root.addView(start)
        preview = PreviewView(this); root.addView(preview, LinearLayout.LayoutParams(-1,0,1f))
        status = TextView(this).apply { text = "Enter API key and connect headphones"; textSize = 16f }; root.addView(status)
        answer = TextView(this).apply { textSize = 20f; text = "" }; val scroll = ScrollView(this).apply { addView(answer) }; root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        capture = Button(this).apply { text = "Capture page (Vol +)"; isEnabled = false; setOnClickListener { takePhoto() } }; root.addView(capture)
        root.addView(Button(this).apply { text = "Send batch (Vol -)"; setOnClickListener { sendBatch() } })
        root.addView(Button(this).apply { text = "Reset batch (hold Vol +)"; setOnClickListener { if (active && !busy) resetBatch() } })
        repeat = Button(this).apply { text = "Repeat answer"; isEnabled = false; setOnClickListener { answerLines().getOrNull(answerIndex)?.let { speak(it) } } }; root.addView(repeat)
        val auto = CheckBox(this).apply { text = "Read answers in sequence"; isChecked = true; setOnCheckedChangeListener { _, checked -> autoAdvance = checked } }; root.addView(auto)
        val nav = LinearLayout(this); root.addView(nav)
        previous = Button(this).apply { text = "Previous"; isEnabled = false; setOnClickListener { moveAnswer(-1) } }; nav.addView(previous, LinearLayout.LayoutParams(0,-2,1f))
        next = Button(this).apply { text = "Next"; isEnabled = false; setOnClickListener { moveAnswer(1) } }; nav.addView(next, LinearLayout.LayoutParams(0,-2,1f))
        root.addView(Button(this).apply { text = "End round (hold)"; setOnLongClickListener { endRound(); true } })
        retry = Button(this).apply { text = "Retry saved photo"; isEnabled = false; setOnClickListener { if (active && !busy && pages.isNotEmpty()) submit(pages.toList()) } }; root.addView(retry)
        cancel = Button(this).apply { text = "Cancel request"; isEnabled = false; setOnClickListener { cancelRequest() } }; root.addView(cancel)
        clear = Button(this).apply { text = "Clear saved data (hold)"; setOnLongClickListener {
            if (!busy) { resetBatch(); photoFile.delete(); batchFile.delete(); last = ""; answer.text = ""; repeat.isEnabled = false; retry.isEnabled = false; updateNav(); status.text = "Saved data cleared" }; true
        } }; root.addView(clear)
        audio.registerAudioDeviceCallback(deviceListener, null)
        tts = TextToSpeech(this) { result ->
            if (result == TextToSpeech.SUCCESS) runOnUiThread {
                speechReady = true; tts?.language = Locale.US; tts?.setSpeechRate(1.25f)
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { if (id != null) runOnUiThread { if (active && id == speechToken && speechGeneration == generation && !isFinishing && !isDestroyed) playFile(File(cacheDir, "speech-$id.wav"), speechGeneration) } }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { runOnUiThread { if (id == speechToken) status.text = "Speech synthesis failed" } }
        })
    }
    private fun headphones(d: AudioDeviceInfo): Boolean = d.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET)
    private fun output() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { headphones(it) }
    private fun begin() {
        if (!geminiEnabled.isChecked && !routerEnabled.isChecked && !extraEnabled.isChecked) { status.text = "Enable at least one provider"; return }
        if (geminiEnabled.isChecked && key.text.toString().isBlank()) { key.error = "Enter a Gemini API key"; return }
        if (geminiEnabled.isChecked && geminiModel.text.toString().isBlank()) { geminiModel.error = "Enter a Gemini model"; return }
        if (routerEnabled.isChecked && routerKey.text.toString().isBlank()) { routerKey.error = "Enter an OpenRouter API key"; return }
        if (routerEnabled.isChecked && routerModel.text.toString().isBlank()) { routerModel.error = "Enter a vision model ID"; return }
        if (extraEnabled.isChecked) {
            val u = try { java.net.URI(extraUrl.text.toString().trim()) } catch (_: Exception) { null }
            if (u == null || u.scheme != "https" || u.host.isNullOrBlank() || u.userInfo != null || u.fragment != null) { extraUrl.error = "Enter a valid HTTPS endpoint"; return }
            if (extraKey.text.toString().isBlank()) { extraKey.error = "Enter API key"; return }
            if (extraModel.text.toString().isBlank()) { extraModel.error = "Enter vision model ID"; return }
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.CAMERA), 1); return }
        getSharedPreferences("provider-settings", MODE_PRIVATE).edit()
            .putBoolean("gemini", geminiEnabled.isChecked).putBoolean("router", routerEnabled.isChecked)
            .putBoolean("extra", extraEnabled.isChecked).putString("routerModel", routerModel.text.toString().trim())
            .putString("extraModel", extraModel.text.toString().trim()).putString("extraUrl", extraUrl.text.toString().trim())
            .putString("geminiModel", geminiModel.text.toString().trim()).putString("geminiBackup", geminiBackup.text.toString().trim())
            .putBoolean("fit", fitLarge.isChecked).putBoolean("twice", readTwice.isChecked)
            .putBoolean("beep", beepOn.isChecked).putBoolean("vibrate", vibrateOn.isChecked).putString("wait", waitSeconds.text.toString().trim()).apply()
        active = true; setSettingsEnabled(false); settingsPanel.visibility = View.GONE; start.isEnabled = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (active) try {
                val provider = future.get(); provider.unbindAll()
                val p = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                camera = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                val bound = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, camera)
                val zoom = bound.cameraInfo.zoomState.value
                if (zoom != null) bound.cameraControl.setZoomRatio(0.8f.coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio))
                capture.isEnabled = true
                last = try { if (batchFile.exists()) batchFile.readText() else "" } catch (_: Exception) { "" }
                answer.text = last; answerIndex = 0; updateNav(); repeat.isEnabled = last.isNotBlank(); retry.isEnabled = pages.isNotEmpty()
                status.text = "Ready. Vol + captures; Vol - sends (then repeats the current answer); hold Vol + for 1.2 s resets. 0.8× if supported."
            } catch (e: Exception) { endRound(); status.text = "Camera error: ${e.message}" }
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) begin() else status.text = "Camera permission required"
        }
    }
    // Volume Up: tap = capture a page, hold 1.2 s = clear the batch.
    // Volume Down: tap = send the batch (or repeat the current answer once answered),
    //              double tap = previous answer, hold 0.8 s = next answer.
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (!active) return super.onKeyDown(keyCode, event)
        val now = SystemClock.elapsedRealtime()
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
            if (event.repeatCount == 0) { volumeUpAt = now; volumeUpHeld = false }
            else if (!volumeUpHeld && now - volumeUpAt >= 1200) {
                volumeUpHeld = true
                if (!busy) resetBatch()
            }
            return true
        }
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0) { volumeDownAt = now; volumeDownHeld = false }
            else if (!volumeDownHeld && now - volumeDownAt >= 800) { volumeDownHeld = true; moveAnswer(1) }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (active && keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
            if (!volumeUpHeld && SystemClock.elapsedRealtime() - volumeUpAt >= 1200) { if (!busy) resetBatch() }
            else if (!volumeUpHeld) takePhoto()
            volumeUpHeld = false
            return true
        }
        if (active && keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (!volumeDownHeld) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastTapAt < 450) { lastTapAt = 0L; moveAnswer(-1) }
                else { lastTapAt = now; sendBatch() }
            }
            volumeDownHeld = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
    // kind: 0 = page captured, 1 = answers ready, 2 = failure.
    private fun feedback(kind: Int) {
        if (beepOn.isChecked) beep(kind)
        if (vibrateOn.isChecked) vibrateFeedback(kind == 2)
    }
    // A short quiet tone sent only to the connected headphones. Nothing plays without headphones.
    private fun beep(kind: Int) {
        try {
            val device = output() ?: return
            val rate = 16000
            val parts = when (kind) {
                0 -> listOf(1000 to 60)
                1 -> listOf(800 to 70, 0 to 30, 1200 to 90)
                else -> listOf(300 to 120, 0 to 60, 300 to 120)
            }
            val total = parts.sumOf { rate * it.second / 1000 }
            val pcm = ShortArray(total)
            var pos = 0
            for ((freq, ms) in parts) {
                val n = rate * ms / 1000
                if (freq > 0) for (i in 0 until n) {
                    val fade = minOf(1f, minOf(i, n - 1 - i) / (rate * 0.005f))
                    pcm[pos + i] = (Math.sin(2.0 * Math.PI * freq * i / rate) * 9000 * fade).toInt().toShort()
                }
                pos += n
            }
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
            if (!t.setPreferredDevice(device)) { t.release(); return }
            t.write(pcm, 0, pcm.size); t.play()
            deadlines.schedule({ try { t.release() } catch (_: Exception) { } }, total * 1000L / rate + 400L, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: Exception) { }
    }
    private fun vibrateFeedback(failed: Boolean = false) {
        val v = getSystemService(android.os.Vibrator::class.java) ?: return
        if (!v.hasVibrator()) return
        val effect = if (failed) android.os.VibrationEffect.createWaveform(longArrayOf(0, 100, 100, 100), -1)
                     else android.os.VibrationEffect.createOneShot(60, android.os.VibrationEffect.DEFAULT_AMPLITUDE)
        v.vibrate(effect)
    }
    private fun resetBatch() {
        stopAudio(); batchSent = false; pages.forEach { it.delete() }; pages.clear()
        last = ""; answer.text = ""; answerIndex = 0; readingPass = 0
        batchFile.delete(); photoFile.delete(); repeat.isEnabled = false; retry.isEnabled = false
        updateNav(); status.text = "New batch. Volume + captures a page."
        feedback(0)
    }
    private fun sendBatch() {
        if (!active || busy) return
        if (pages.isNotEmpty() && !batchSent) { submit(pages.toList()); return }
        answerLines().getOrNull(answerIndex)?.let { speak(it) }
    }
    private fun takePhoto() {
        val c = camera ?: return
        if (!active || busy) return
        stopAudio(); generation++; val id = generation; busy = true; updateNav(); capture.isEnabled = false; retry.isEnabled = false; cancel.isEnabled = true
        status.text = "Capturing…"
        val file = File(cacheDir, "capture-$id.jpg")
        c.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), androidx.core.content.ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                if (!active || id != generation) { file.delete(); return }
                try {
                    pages.add(file); batchSent = false; last = ""; answer.text = ""; repeat.isEnabled = false; answerIndex = 0; busy = false; capture.isEnabled = true; cancel.isEnabled = false
                    retry.isEnabled = false; updateNav()
                    status.text = "Page ${pages.size} captured. Volume + adds; Volume - sends."
                    feedback(0)
                }
                catch (_: Exception) { file.delete(); busy = false; updateNav(); capture.isEnabled = true; cancel.isEnabled = false; feedback(2); status.text = "Could not save photo" }
            }
            override fun onError(exception: ImageCaptureException) { file.delete(); if (id == generation) { busy = false; updateNav(); capture.isEnabled = true; cancel.isEnabled = false; retry.isEnabled = pages.isNotEmpty(); feedback(2); status.text = "Capture failed; try again" } }
        })
    }
    private fun cancelRequest() {
        generation++; request?.cancel(true); connections.forEach { it.disconnect() }; stopAudio()
        busy = false; updateNav(); capture.isEnabled = active && camera != null; cancel.isEnabled = false
        retry.isEnabled = active && pages.isNotEmpty(); repeat.isEnabled = active && last.isNotBlank()
        status.text = "Cancelled; saved photo available for retry"
    }
    private fun submit(files: List<File>) {
        if (!active) return
        stopAudio(); generation++; val id = generation; busy = true; updateNav()
        capture.isEnabled = false; retry.isEnabled = false; cancel.isEnabled = true; repeat.isEnabled = false
        status.text = "Preparing ${files.size} page(s)…"
        val providers = configuredProviders()
        val fit = fitLarge.isChecked
        val waitMs = (waitSeconds.text.toString().toIntOrNull() ?: 30).coerceIn(10, 90) * 1000L
        request = worker.submit lbl@{
            try {
                val photos = prepareImages(files, fit)
                if (id != generation) return@lbl
                val mb = photos.sumOf { it.size.toLong() } / 1_000_000.0
                val mbText = String.format(Locale.US, "%.1f", mb)
                runOnUiThread { if (id == generation) status.text = "Sending ${photos.size} page(s), $mbText MB…" }
                // Encode once and share the text between all providers (saves memory).
                val encoded = photos.map { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
                val attemptMs = maxOf(waitMs, 15000L + (mb * 2500).toLong()).coerceAtMost(90000L).toInt()
                val outcome = solveParallel(encoded, providers, attemptMs, id)
                runOnUiThread {
                    if (active && id == generation) {
                        val result = outcome.text ?: ""
                        last = result; try { batchFile.writeText(result) } catch (_: Exception) { }
                        batchSent = true
                        answer.text = result; answerIndex = 0; updateNav(); busy = false; updateNav(); capture.isEnabled = true; retry.isEnabled = pages.isNotEmpty(); cancel.isEnabled = false; repeat.isEnabled = true
                        status.text = "Batch ready (${outcome.name}) — check answers and numbering"; feedback(1)
                        readingPass = 0; speak(answerLines().firstOrNull() ?: result)
                    }
                }
            } catch (e: OutOfMemoryError) {
                failRequest(id, "Not enough memory; send fewer pages at once")
            } catch (e: Exception) {
                failRequest(id, e.message ?: "Request failed")
            }
        }
    }
    private fun failRequest(id: Int, message: String) {
        runOnUiThread {
            if (active && id == generation) {
                busy = false; updateNav(); capture.isEnabled = true; retry.isEnabled = pages.isNotEmpty(); cancel.isEnabled = false; repeat.isEnabled = last.isNotBlank()
                feedback(2); status.text = "$message. Batch retained; retry with Volume -."
            }
        }
    }
    // Single pages and small batches are sent as the original JPEGs. Large batches are shrunk
    // step by step so the request stays under provider limits (about 20 MB for Gemini) and uploads in time.
    private fun prepareImages(files: List<File>, fit: Boolean): List<ByteArray> {
        val originals = files.map { it.readBytes() }
        val total = originals.sumOf { it.size.toLong() }
        if (!fit || total <= 8_000_000L) return originals
        var shrunk = originals
        for ((side, quality) in listOf(2400 to 85, 1800 to 80, 1400 to 75)) {
            shrunk = originals.mapIndexed { i, raw -> shrink(files[i], raw, side, quality) }
            if (shrunk.sumOf { it.size.toLong() } <= 11_000_000L) return shrunk
        }
        if (shrunk.sumOf { it.size.toLong() } > 14_000_000L) throw IOException("Batch too large even after shrinking; send fewer pages at once")
        return shrunk
    }
    private fun shrink(file: File, raw: ByteArray, maxSide: Int, quality: Int): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val longSide = maxOf(bounds.outWidth, bounds.outHeight)
        if (longSide <= 0) return raw
        val rotation = try {
            when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) { 0 }
        var sample = 1
        while (longSide / (sample * 2) >= maxSide) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return raw
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bmp.width, bmp.height))
        val m = Matrix(); m.postRotate(rotation.toFloat()); m.postScale(scale, scale)
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, quality, bos)
        if (out !== bmp) bmp.recycle()
        out.recycle()
        return bos.toByteArray()
    }
    private fun setSettingsEnabled(enabled: Boolean) {
        listOf(key, geminiModel, geminiBackup, routerKey, routerModel, geminiEnabled, routerEnabled, extraEnabled, extraUrl, extraKey, extraModel, fitLarge, readTwice, beepOn, vibrateOn, waitSeconds).forEach { it.isEnabled = enabled }
    }
    private fun configuredProviders(): List<Provider> {
        val list = mutableListOf<Provider>()
        if (geminiEnabled.isChecked) list.add(Provider("Gemini", key.text.toString().trim(), geminiModel.text.toString().trim().removePrefix("models/"), "", true, geminiBackup.text.toString().trim().removePrefix("models/")))
        if (routerEnabled.isChecked) list.add(Provider("OpenRouter", routerKey.text.toString().trim(), routerModel.text.toString().trim(), "https://openrouter.ai/api/v1/chat/completions"))
        if (extraEnabled.isChecked) list.add(Provider("Compatible API", extraKey.text.toString().trim(), extraModel.text.toString().trim(), extraUrl.text.toString().trim()))
        return list
    }
    private class Outcome(val name: String, val text: String?, val error: String?, val gemini: Boolean)
    // Enabled providers race on the same pages. When Gemini is enabled and another provider answers first,
    // wait a short grace period for Gemini and prefer it, since it is usually the more accurate one.
    private fun solveParallel(images: List<String>, providers: List<Provider>, attemptMs: Int, id: Int): Outcome {
        val completion = java.util.concurrent.ExecutorCompletionService<Outcome>(engines)
        val tasks = providers.map { provider ->
            completion.submit(java.util.concurrent.Callable {
                try { Outcome(provider.name, solveWithRetry(images, provider, attemptMs, id), null, provider.gemini) }
                catch (e: Exception) { Outcome(provider.name, null, e.message ?: "${provider.name} failed", provider.gemini) }
            })
        }
        val errors = mutableListOf<String>()
        var backup: Outcome? = null
        var pending = tasks.size
        var geminiPending = providers.any { it.gemini }
        try {
            while (pending > 0) {
                if (id != generation || Thread.currentThread().isInterrupted) throw IOException("Cancelled")
                val future = if (backup == null) completion.take()
                             else completion.poll(2500L, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                pending--
                val o = future.get()
                if (o.gemini) geminiPending = false
                if (o.text != null) {
                    if (o.gemini) return o
                    if (backup == null) backup = o
                } else errors.add(o.error ?: "Provider failed")
                if (backup != null && !geminiPending) return backup
            }
            backup?.let { return it }
            throw IOException(errors.joinToString("; ").ifBlank { "No provider returned an answer" })
        } finally {
            tasks.forEach { it.cancel(true) }
            connections.forEach { it.disconnect() }
        }
    }
    private fun answerLines(): List<String> = last.substringBefore("\n\nCheck numbering:")
        .lines().filter { it.isNotBlank() }
    private fun updateNav() {
        val lines = answerLines()
        previous.isEnabled = active && !busy && answerIndex > 0
        next.isEnabled = active && !busy && answerIndex < lines.lastIndex
    }
    private fun moveAnswer(delta: Int) {
        if (!active || busy) return
        val lines = answerLines()
        if (lines.isEmpty()) return
        answerIndex = (answerIndex + delta).coerceIn(0, lines.lastIndex)
        updateNav()
        status.text = "Answer ${answerIndex + 1} of ${lines.size}"
        speak(lines[answerIndex])
    }
    private class ApiFailure(val retryable: Boolean, message: String, val code: Int = 0, val timedOut: Boolean = false) : IOException(message)
    private fun shortError(text: String): String {
        val msg = try { JSONObject(text).getJSONObject("error").optString("message", text) } catch (_: Exception) { text }
        return msg.take(110).ifBlank { "check key, quota or service" }
    }
    private fun jsonOnly(s: String): String {
        val a = s.indexOf('{'); val b = s.lastIndexOf('}')
        return if (a >= 0 && b > a) s.substring(a, b + 1) else s
    }
    // Two tries per model. A wrong model name (404) or a timeout moves on to the backup model straight away.
    private fun solveWithRetry(images: List<String>, provider: Provider, attemptMs: Int, id: Int): String {
        val deadline = SystemClock.elapsedRealtime() + maxOf(60000L, attemptMs * 2L + 5000L)
        val models = listOf(provider.model, provider.backup).filter { it.isNotBlank() }.distinct()
        var lastError: IOException = IOException("${provider.name}: no model set")
        for (model in models) {
            var attempt = 0
            while (true) {
                if (Thread.currentThread().isInterrupted || id != generation) throw IOException("Cancelled")
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining < 1000) throw IOException("${provider.name}: request deadline reached")
                val attemptNumber = attempt + 1
                runOnUiThread { if (id == generation) status.text = "${provider.name}: $model (try $attemptNumber)…" }
                try { return solve(images, provider.key, minOf(remaining, attemptMs.toLong()).toInt(), provider, model) }
                catch (e: IOException) {
                    lastError = e
                    val failure = e as? ApiFailure
                    if (failure != null && (failure.code == 404 || failure.timedOut)) break
                    if (failure != null && !failure.retryable) throw e
                    if (attempt >= 1) break
                    attempt++
                    if (SystemClock.elapsedRealtime() + 500L + 1000 >= deadline) throw e
                    Thread.sleep(500L)
                }
            }
        }
        throw lastError
    }
    private fun solve(images: List<String>, apiKey: String, timeout: Int, provider: Provider, model: String): String {
        val prompt = "Read ALL visible quiz questions across the supplied images in capture order (possibly 5-20). Solve each independently, including true/false, multiple choice, matching and calculations. Preserve printed question numbers and reading order. Do not invent missing questions or numbers. Return JSON only: {\"answers\":[{\"number\":\"1\",\"answer\":\"B\",\"uncertain\":false}]}. For unreadable or uncertain items use answer Uncertain and uncertain true. For matching use pairs like 1-C, 2-A. For calculations give final value with units if needed. Include every visible question, not just the first."
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        images.forEach { image -> parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", image))) }
        val gen = JSONObject().put("temperature", 0.1).put("maxOutputTokens", 8192).put("responseMimeType", "application/json")
        // A small thinking budget keeps calculations accurate without a long wait.
        if (provider.gemini && model.startsWith("gemini-2.5-flash") && !model.contains("lite")) gen.put("thinkingConfig", JSONObject().put("thinkingBudget", 1024))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts))).put("generationConfig", gen)
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        images.forEach { image -> content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$image"))) }
        val payload = if (provider.gemini) body else JSONObject()
            .put("model", model).put("temperature", 0.1)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val endpoint = if (provider.gemini) "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent" else provider.endpoint
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        connections.add(conn)
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val alarm = deadlines.schedule({ timedOut.set(true); conn.disconnect() }, timeout.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS)
        try {
            conn.instanceFollowRedirects = false; conn.requestMethod = "POST"; conn.connectTimeout = timeout; conn.readTimeout = timeout; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json"); if (!provider.gemini) conn.setRequestProperty("Authorization", "Bearer $apiKey") else conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errText = try { conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "" } catch (_: Exception) { "" }
                throw ApiFailure(code == 429 || code in 500..599, "${provider.name} HTTP $code: ${shortError(errText)}", code)
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val raw = if (!provider.gemini) {
                val choice = json.getJSONArray("choices").getJSONObject(0)
                if (choice.optString("finish_reason") == "length") throw ApiFailure(false, "${provider.name} response truncated")
                choice.getJSONObject("message").getString("content").trim()
                    .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            } else {
            val candidates = json.optJSONArray("candidates") ?: throw ApiFailure(false, "No answer returned by Gemini")
            if (candidates.length() == 0) throw ApiFailure(false, "No answer returned by Gemini")
            val candidate = candidates.getJSONObject(0)
            if (candidate.optString("finishReason") == "MAX_TOKENS") throw ApiFailure(false, "Response truncated; try a smaller section")
            val p = candidate.getJSONObject("content").getJSONArray("parts")
            (0 until p.length()).mapNotNull { p.getJSONObject(it).optString("text").takeIf { s -> s.isNotBlank() } }.joinToString(" ").trim()
            }
            val items = JSONObject(jsonOnly(raw)).getJSONArray("answers")
            if (items.length() == 0) throw ApiFailure(false, "No questions recognized")
            val seen = mutableSetOf<String>(); val warnings = mutableListOf<String>()
            val numbers = mutableListOf<Int>()
            val lines = (0 until items.length()).map { i ->
                val item = items.getJSONObject(i); val number = item.optString("number", "?").trim()
                if (!seen.add(number)) warnings.add("Duplicate number $number")
                number.toIntOrNull()?.let { numbers.add(it) }
                if (number.isBlank() || number == "?") warnings.add("Unreadable question number")
                val value = item.optString("answer", "Uncertain").trim().ifBlank { "Uncertain" }
                "$number. " + if (item.optBoolean("uncertain", false)) "Uncertain" else value
            }
            if (numbers.size > 1) {
                val sorted = numbers.distinct().sorted()
                for (i in 1 until sorted.size) if (sorted[i].toLong() - sorted[i-1].toLong() > 1) warnings.add("Gap between ${sorted[i-1]} and ${sorted[i]}")
            }
            return lines.joinToString("\n") + if (warnings.isEmpty()) "" else "\n\nCheck numbering: " + warnings.joinToString("; ")
        } catch (e: org.json.JSONException) { throw ApiFailure(false, "${provider.name}: invalid or incomplete response") }
        catch (e: ApiFailure) { throw e }
        catch (e: IOException) {
            if (timedOut.get() || e is SocketTimeoutException) throw ApiFailure(true, "${provider.name} timed out", 0, true)
            throw e
        }
        finally { alarm.cancel(false); conn.disconnect(); connections.remove(conn) }
    }
    private fun stopAudio() {
        speechToken = ""; tts?.stop()
        val old = track; track = null
        if (old != null) { try { routeListener?.let { old.removeOnRoutingChangedListener(it) }; old.setVolume(0f); old.pause(); old.flush(); old.release() } catch (_: Exception) {} }
        routeListener = null; speechDeviceId = -1
    }
    private fun speak(text: String) {
        stopAudio()
        if (output() == null) { status.text = "No headphones: answer shown on screen only"; return }
        if (!speechReady) { status.text = "Speech engine not ready"; return }
        // Synthesize to a private file; never use TTS speaker playback.
        val id = (++speechId).toString(); speechToken = id; speechGeneration = generation; val f = File(cacheDir, "speech-$id.wav")
        tts?.synthesizeToFile(text, Bundle(), f, id)
    }
    private fun playFile(file: File, id: Int) {
        // Play PCM WAV through a preferred headphone route. Mute until route is verified.
        try {
            val device = output() ?: return
            val bytes = file.readBytes(); file.delete()
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(String(bytes,0,4) == "RIFF" && String(bytes,8,4) == "WAVE")
            var pos = 12; var rate = 0; var channels = 0; var bits = 0; var offset = -1; var size = 0
            while (pos + 8 <= bytes.size) {
                val tag = String(bytes,pos,4); val n = b.getInt(pos+4); require(n >= 0 && pos+8L+n <= bytes.size)
                if (tag == "fmt ") { require(b.getShort(pos+8).toInt() == 1); channels = b.getShort(pos+10).toInt(); rate = b.getInt(pos+12); bits = b.getShort(pos+22).toInt() }
                if (tag == "data") { offset = pos+8; size = n; break }
                pos += 8+n+(n%2)
            }
            require(offset >= 0 && bits == 16 && channels in 1..2 && rate > 0)
            val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            require(min > 0)
            val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(min, 4096)).build()
            if (!t.setPreferredDevice(device)) { t.release(); status.text = "Headphone route unavailable"; return }
            track = t; speechDeviceId = device.id
            val listener = AudioRouting.OnRoutingChangedListener { routing ->
                runOnUiThread {
                    if (track === t && (routing.routedDevice?.id != speechDeviceId || routing.routedDevice?.let { headphones(it) } != true)) {
                        stopAudio(); status.text = "Audio route changed; playback stopped"
                    }
                }
            }
            routeListener = listener; t.addOnRoutingChangedListener(listener, android.os.Handler(mainLooper))
            t.setVolume(0f); t.play()
            // Verify route before submitting any audible data.
            root.postDelayed({
                if (track !== t || !active || speechGeneration != id) return@postDelayed
                val routed = t.routedDevice
                if (routed == null || !headphones(routed) || routed.id != device.id) { stopAudio(); status.text = "Headphone route not confirmed; audio blocked"; return@postDelayed }
                t.setVolume(1f)
                audioWorker.execute {
                    var written = 0
                    while (written < size && track === t) {
                        val routed = t.routedDevice
                        if (routed == null || routed.id != device.id || !headphones(routed)) {
                            runOnUiThread { if (track === t) { stopAudio(); status.text = "Audio route lost; playback stopped" } }; break
                        }
                        val count = try { t.write(bytes, offset+written, minOf(2048, size-written), AudioTrack.WRITE_BLOCKING) } catch (_: Exception) { break }
                        if (count <= 0) break
                        written += count
                    }
                    // Wait for queued PCM to finish before advancing. Stop if cancelled
                    // or if Android changes the audio route.
                    val frameBytes = channels * 2
                    val targetFrames = size / frameBytes
                    val until = SystemClock.elapsedRealtime() + (size.toLong() * 1000 / (rate * frameBytes)) + 3000
                    while (track === t && t.playbackHeadPosition.toLong() < targetFrames && SystemClock.elapsedRealtime() < until) {
                        try { Thread.sleep(40) } catch (_: InterruptedException) { return@execute }
                    }
                    runOnUiThread {
                        if (track === t && active && speechGeneration == generation) {
                            val finished = t.playbackHeadPosition.toLong() >= targetFrames
                            stopAudio()
                            if (finished && autoAdvance) {
                                if (answerIndex < answerLines().lastIndex) moveAnswer(1)
                                else if (readTwice.isChecked && readingPass == 0 && answerLines().isNotEmpty()) {
                                    readingPass = 1; answerIndex = 0; updateNav(); speak(answerLines()[0])
                                }
                            }
                        }
                    }
                }
            }, 150)
        } catch (e: Exception) { stopAudio(); status.text = "Audio unavailable; answer shown on screen" }
    }
    private fun endRound() {
        pages.forEach { it.delete() }; pages.clear(); active = false; generation++; busy = false; request?.cancel(true); connections.forEach { it.disconnect() }; stopAudio(); camera = null
        cancel.isEnabled = false; retry.isEnabled = false
        ProcessCameraProvider.getInstance(this).let { f -> if (f.isDone) try { f.get().unbindAll() } catch (_: Exception) {} }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); setSettingsEnabled(true); settingsPanel.visibility = View.VISIBLE; start.isEnabled = true; capture.isEnabled = false; repeat.isEnabled = false; last = ""; answerIndex = 0; updateNav(); answer.text = ""; status.text = "Round ended; last batch saved"
    }
    override fun onStop() { if (active) endRound(); super.onStop() }
    override fun onDestroy() { stopAudio(); tts?.shutdown(); audio.unregisterAudioDeviceCallback(deviceListener); worker.shutdownNow(); engines.shutdownNow(); audioWorker.shutdownNow(); deadlines.shutdownNow(); super.onDestroy() }
}
