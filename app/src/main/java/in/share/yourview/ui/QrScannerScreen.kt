package `in`.share.yourview.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import `in`.share.yourview.R
import `in`.share.yourview.ui.theme.YvBorder
import `in`.share.yourview.ui.theme.YvInk
import `in`.share.yourview.ui.theme.YvPrimary
import `in`.share.yourview.ui.theme.YvSoftAccent
import `in`.share.yourview.ui.theme.YvSurface

@Composable
fun QrScannerScreen(
    onQrPayloadDetected: (String) -> Boolean,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var invalidScanMessage by remember { mutableStateOf<String?>(null) }
    var handledScan by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0E0D))
    ) {
        if (hasCameraPermission) {
            val cameraController = remember(context) {
                LifecycleCameraController(context).apply {
                    cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                }
            }
            val barcodeScanner = remember {
                val options = BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build()
                BarcodeScanning.getClient(options)
            }

            DisposableEffect(lifecycleOwner, cameraController) {
                val executor = ContextCompat.getMainExecutor(context)
                cameraController.setImageAnalysisAnalyzer(
                    executor,
                    MlKitAnalyzer(
                        listOf(barcodeScanner),
                        CameraController.COORDINATE_SYSTEM_VIEW_REFERENCED,
                        executor
                    ) { result ->
                        if (handledScan) return@MlKitAnalyzer
                        val barcodes = result?.getValue(barcodeScanner).orEmpty()
                        for (barcode in barcodes) {
                            val raw = barcode.rawValue ?: continue
                            if (onQrPayloadDetected(raw)) {
                                handledScan = true
                                onNavigateBack()
                                break
                            } else {
                                invalidScanMessage = context.getString(R.string.scanner_invalid_qr)
                            }
                        }
                    }
                )
                cameraController.bindToLifecycle(lifecycleOwner)
                onDispose {
                    cameraController.clearImageAnalysisAnalyzer()
                    cameraController.unbind()
                    barcodeScanner.close()
                }
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        controller = cameraController
                    }
                }
            )

            // Editorial Viewfinder Reticle Overlay
            Canvas(modifier = Modifier.fillMaxSize()) {
                val boxSize = minOf(size.width, size.height) * 0.64f
                val left = (size.width - boxSize) / 2f
                val top = (size.height - boxSize) / 2f

                drawRect(color = Color(0x99000000))
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(left, top),
                    size = Size(boxSize, boxSize),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    blendMode = BlendMode.Clear
                )

                val strokePx = 4.dp.toPx()
                val cornerLen = 32.dp.toPx()
                val goldAccent = Color(0xFFE7C278)

                // Top-left bracket
                drawLine(goldAccent, Offset(left, top + cornerLen), Offset(left, top), strokePx, StrokeCap.Square)
                drawLine(goldAccent, Offset(left, top), Offset(left + cornerLen, top), strokePx, StrokeCap.Square)
                // Top-right bracket
                drawLine(goldAccent, Offset(left + boxSize - cornerLen, top), Offset(left + boxSize, top), strokePx, StrokeCap.Square)
                drawLine(goldAccent, Offset(left + boxSize, top), Offset(left + boxSize, top + cornerLen), strokePx, StrokeCap.Square)
                // Bottom-left bracket
                drawLine(goldAccent, Offset(left, top + boxSize - cornerLen), Offset(left, top + boxSize), strokePx, StrokeCap.Square)
                drawLine(goldAccent, Offset(left, top + boxSize), Offset(left + cornerLen, top + boxSize), strokePx, StrokeCap.Square)
                // Bottom-right bracket
                drawLine(goldAccent, Offset(left + boxSize - cornerLen, top + boxSize), Offset(left + boxSize, top + boxSize), strokePx, StrokeCap.Square)
                drawLine(goldAccent, Offset(left + boxSize, top + boxSize - cornerLen), Offset(left + boxSize, top + boxSize), strokePx, StrokeCap.Square)

                drawRoundRect(
                    color = Color.White.copy(alpha = 0.25f),
                    topLeft = Offset(left, top),
                    size = Size(boxSize, boxSize),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        } else {
            // Permission Rationale State
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = 420.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = YvSurface,
                    border = BorderStroke(1.dp, YvBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            tint = YvPrimary,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = stringResource(R.string.scanner_permission_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = YvInk,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(R.string.scanner_permission_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Button(
                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("grant_camera_permission_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = YvPrimary)
                        ) {
                            Text(stringResource(R.string.scanner_grant_permission))
                        }
                    }
                }
            }
        }

        // Top Bar Overlay
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("scanner_back_button"),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color(0xCC17181B),
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.wa_back_desc)
                    )
                }
                Text(
                    text = stringResource(R.string.scanner_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = if (hasCameraPermission) Color.White else YvInk
                )
            }

            Image(
                painter = painterResource(id = R.drawable.ic_yv_logo),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(6.dp))
            )
        }

        // Bottom Instruction Card
        if (hasCameraPermission) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(20.dp)
                    .widthIn(max = 460.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                invalidScanMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            textAlign = TextAlign.Center
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = YvSoftAccent.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, YvPrimary.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = stringResource(R.string.scanner_instruction),
                        style = MaterialTheme.typography.bodyMedium,
                        color = YvInk,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }
}
