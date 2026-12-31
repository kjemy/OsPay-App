package com.ospay.listener.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.ospay.listener.BuildConfig
import com.ospay.listener.pairing.PairingClient
import com.ospay.listener.pairing.PairingResult
import com.ospay.listener.pairing.QrPayloadParser
import com.ospay.listener.sync.EventSyncWorker
import com.ospay.listener.sync.HeartbeatWorker
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Single-use QR pairing screen backed by CameraX + MLKit QR detection.
 * Validates strict HTTPS + expiry via `QrPayloadParser`, pairs via `PairingClient`,
 * persists credentials strictly in `SecureCredentialStore`, and never exposes the pairing token.
 */
@Composable
fun QrPairScreen(
    onPaired: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val primaryColor = remember { Color(AndroidColor.parseColor(BuildConfig.PRIMARY_COLOR_HEX)) }
    val dangerColor = remember { Color(AndroidColor.parseColor(BuildConfig.DANGER_COLOR_HEX)) }
    val successColor = remember { Color(AndroidColor.parseColor(BuildConfig.SUCCESS_COLOR_HEX)) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var statusMessage by remember { mutableStateOf("Align the single-use pairing QR code inside the frame.") }
    var isError by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    val handlingScan = remember { AtomicBoolean(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            isError = true
            statusMessage = "Camera permission is required to scan the pairing QR code."
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val barcodeScanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build(),
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { barcodeScanner.close() }
            analysisExecutor.shutdown()
        }
    }

    fun handleQrRawValue(rawValue: String) {
        if (!handlingScan.compareAndSet(false, true)) return
        isSubmitting = true
        isError = false
        statusMessage = "Verifying QR payload..."

        val parsed = runCatching { QrPayloadParser.parseAndValidate(rawValue) }.getOrElse { err ->
            isSubmitting = false
            isError = true
            statusMessage = when (err.message) {
                "HTTPS_REQUIRED" -> "Rejected: server URL must use HTTPS."
                "PAIRING_QR_EXPIRED" -> "Rejected: QR pairing code expired."
                else -> "Rejected: invalid pairing QR payload."
            }
            handlingScan.set(false)
            return
        }

        scope.launch {
            val result = withContext(Dispatchers.IO) {
                PairingClient.pair(context, parsed)
            }
            isSubmitting = false
            when (result) {
                is PairingResult.Success -> {
                    isError = false
                    statusMessage = "Paired device ${result.deviceUid}."
                    HeartbeatWorker.enqueueNow(context)
                    EventSyncWorker.enqueueNow(context)
                    onPaired()
                }
                is PairingResult.Error -> {
                    isError = true
                    statusMessage = "Pairing failed: ${result.code}"
                    handlingScan.set(false)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text = "${BuildConfig.APP_NAME} — QR Pair", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val providerFuture = ProcessCameraProvider.getInstance(ctx)
                            providerFuture.addListener(
                                {
                                    val cameraProvider = providerFuture.get()
                                    val preview = Preview.Builder().build().also {
                                        it.setSurfaceProvider(previewView.surfaceProvider)
                                    }
                                    val analysis = ImageAnalysis.Builder()
                                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                        .build()
                                        .also { analyzer ->
                                            analyzer.setAnalyzer(analysisExecutor) { imageProxy ->
                                                val mediaImage = imageProxy.image
                                                if (mediaImage != null && !isSubmitting) {
                                                    val inputImage = InputImage.fromMediaImage(
                                                        mediaImage,
                                                        imageProxy.imageInfo.rotationDegrees,
                                                    )
                                                    barcodeScanner.process(inputImage)
                                                        .addOnSuccessListener { barcodes ->
                                                            val raw = barcodes.firstOrNull {
                                                                !it.rawValue.isNullOrBlank()
                                                            }?.rawValue
                                                            if (raw != null) {
                                                                handleQrRawValue(raw)
                                                            }
                                                        }
                                                        .addOnCompleteListener {
                                                            imageProxy.close()
                                                        }
                                                } else {
                                                    imageProxy.close()
                                                }
                                            }
                                        }
                                    runCatching {
                                        cameraProvider.unbindAll()
                                        cameraProvider.bindToLifecycle(
                                            lifecycleOwner,
                                            CameraSelector.DEFAULT_BACK_CAMERA,
                                            preview,
                                            analysis,
                                        )
                                    }
                                },
                                ContextCompat.getMainExecutor(ctx),
                            )
                            previewView
                        },
                    )
                } else {
                    Button(
                        onClick = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                        colors = ButtonDefaults.buttonColors(containerColor = primaryColor),
                    ) {
                        Text(text = "Grant Camera Permission")
                    }
                }
            }
        }

        Text(
            text = statusMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                isError -> dangerColor
                isSubmitting -> primaryColor
                statusMessage.startsWith("Paired") -> successColor
                else -> MaterialTheme.colorScheme.onSurface
            },
        )

        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = "Back to Diagnostics")
        }
    }
}
