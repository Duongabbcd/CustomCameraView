package com.ezt.video.customcameraview

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.RecyclerView
import com.ezt.video.customcameraview.Common.gone
import com.ezt.video.customcameraview.Common.visible
import com.ezt.video.customcameraview.databinding.ActivityCameraBinding
import com.ezt.video.customcameraview.databinding.ItemProgressBinding
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream


class CameraActivity : BaseActivity<ActivityCameraBinding>(ActivityCameraBinding::inflate) {
    private var imagePath = ""
    private var isFlash = false

    private var lensFacing = CameraSelector.LENS_FACING_BACK

    private lateinit var imageCapture: ImageCapture
    private var camera: Camera? = null
    private var imageRotation = 1
    private lateinit var progressAdapter: ProgressAdapter


    private var isBack = false
    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            // 1️⃣ Convert Uri to a temp JPEG file < 4MB
            val tempFile = createJpegFileFromUri(uri, this)
            binding.analyzingLayout.visible()

            binding.bottomController.gone()
            binding.backBtn.gone()
            binding.flashIcon.gone()
            binding.guideBtn.gone()
        }
    }

    fun createJpegFileFromUri(uri: Uri, context: Context): File {
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Cannot open input stream from URI")

        val bitmap = BitmapFactory.decodeStream(inputStream)
        inputStream.close()

        var quality = 100
        var outputBytes: ByteArray
        do {
            val baos = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            outputBytes = baos.toByteArray()
            quality -= 5
        } while (outputBytes.size > 4 * 1024 * 1024 && quality > 10) // <4MB

        // Save to temp file
        val tempFile = File(context.cacheDir, "selected_image.jpg")
        FileOutputStream(tempFile).use { fos ->
            fos.write(outputBytes)
        }

        return tempFile
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        progressAdapter = ProgressAdapter(listOf(
            resources.getString(R.string.analyzing_food),
            resources.getString(R.string.analyzing_volume),
            resources.getString(R.string.analyzing_calories),
        ))
        binding.allProgress.adapter = progressAdapter
//        binding.allProgress.layoutParams = binding.allProgress.layoutParams.apply {
//            height = if (RemoteConfig.ADS_DISABLE == "1") {
//                30.toDp
//            } else {
//                ViewGroup.LayoutParams.WRAP_CONTENT
//            }
//        }
        


        // Full screen
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { // API 30+
            window.insetsController?.hide(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
        } else {
            // For older versions, use deprecated method
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        }

        if (hasCameraPermission(this@CameraActivity)) {
            startCamera()
        } else {
            requestCameraPermission()
        }

        binding.apply {
            overlayView.post {
                val holeBottom = overlayView.getHoleRect().bottom.toInt()
                val params = analyzingLayout.layoutParams as ConstraintLayout.LayoutParams
                params.topMargin = holeBottom + 22.dp.toInt()
                analyzingLayout.layoutParams = params
            }


            backBtn.setOnClickListener {
                isBack = true
            }

            takePhoto.setOnClickListener {
                if (hasCameraPermission(
                        this@CameraActivity
                    )
                ) {
                    takePhoto()
                } else {
                    showGoToSettingsDialog()
                }
            }

            flashIcon.setOnClickListener {
                if (isFlash) {
                    flashIcon.setImageResource(
                        R.drawable.icon_unflash
                    )
                } else {
                    flashIcon.setImageResource(
                        R.drawable.icon_flash
                    )
                }
                isFlash = !isFlash
            }

            reverseCam.setOnClickListener {
                if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                    lensFacing = CameraSelector.LENS_FACING_FRONT
                    imageRotation = 2
                } else {
                    lensFacing = CameraSelector.LENS_FACING_BACK
                    imageRotation = 1
                }

                // Restart camera with the new lens
                startCamera()
            }

            gallery.setOnClickListener {
                pickImageLauncher.launch("image/*") // Only images
            }


        }
    }



    private fun showGoToSettingsDialog() {
        Common.showDialogGoToSetting(this) { result ->
            if (result) {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                }
                startActivity(intent)
            } else {
                Toast.makeText(this, getString(R.string.permission_denied), Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }


    private fun requestCameraPermission() {
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.CAMERA),
            100
        )
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val rotation = binding.previewView.display?.rotation ?: Surface.ROTATION_0
            val preview = Preview.Builder()
                .setTargetRotation(rotation)
                .build()
                .apply {
                    setSurfaceProvider(binding.previewView.surfaceProvider)
                }

            val radiusPx = 0.dp
            binding.previewView.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            binding.previewView.clipToOutline = true

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(
                    if (isFlash) ImageCapture.FLASH_MODE_ON
                    else ImageCapture.FLASH_MODE_OFF
                )
                .setTargetRotation(rotation)
                .build()

            // Dynamically choose camera based on lensFacing
            val cameraSelector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()

            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageCapture
                )
            } catch (exc: Exception) {
                Log.e("CameraX", "Use case binding failed", exc)
            }
        }, ContextCompat.getMainExecutor(this))
    }


    private fun takePhoto() {
        val imageCapture = imageCapture ?: return

        if (!isCancelled) {
            updateLoadingUI()
        }

        val previewView = findViewById<PreviewView>(R.id.previewView)
        val overlay = findViewById<SquareHoleOverlayView>(R.id.overlayView)

        // 1️⃣ Get preview bitmap (what user actually sees)
        val previewBitmap = previewView.bitmap
        if (previewBitmap == null) {
            Log.e(TAG, "Preview bitmap is null")
            return
        }

        // 2️⃣ Get holeRect from overlay
        val holeRect = overlay.getHoleRect()

        // 3️⃣ Convert holeRect → PreviewView coordinates
        val overlayLoc = IntArray(2)
        val previewLoc = IntArray(2)

        overlay.getLocationOnScreen(overlayLoc)
        previewView.getLocationOnScreen(previewLoc)

        val holeInPreview = Rect(
            (holeRect.left + overlayLoc[0] - previewLoc[0]).toInt(),
            (holeRect.top + overlayLoc[1] - previewLoc[1]).toInt(),
            (holeRect.right + overlayLoc[0] - previewLoc[0]).toInt(),
            (holeRect.bottom + overlayLoc[1] - previewLoc[1]).toInt()
        )

        // 4️⃣ Clamp to bitmap bounds (VERY IMPORTANT)
        val safeRect = Rect(
            holeInPreview.left.coerceIn(0, previewBitmap.width),
            holeInPreview.top.coerceIn(0, previewBitmap.height),
            holeInPreview.right.coerceIn(0, previewBitmap.width),
            holeInPreview.bottom.coerceIn(0, previewBitmap.height)
        )

        if (safeRect.width() <= 0 || safeRect.height() <= 0) {
            Log.e(TAG, "Invalid crop rect: $safeRect")
            return
        }

        // 5️⃣ Crop bitmap ✂️
        val croppedBitmap = Bitmap.createBitmap(
            previewBitmap,
            safeRect.left,
            safeRect.top,
            safeRect.width(),
            safeRect.height()
        )

        // 6️⃣ Save cropped bitmap
        val croppedFile = File.createTempFile("preview_crop_", ".jpg", cacheDir)
        FileOutputStream(croppedFile).use {
            croppedBitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
        }

        Log.d(TAG, "Preview crop saved: ${croppedFile.absolutePath}")

        // 7️⃣ Keep your existing flow
        imagePath = croppedFile.absolutePath
    }


    private fun updateLoadingUI() {
        binding.analyzingLayout.visible()
        binding.bottomController.gone()
        binding.backBtn.gone()
        binding.flashIcon.gone()
        binding.guideBtn.gone()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == 100 &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {

            startCamera()
        }
    }
    
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
    }

    companion object {
        private val TAG = CameraActivity::class.java.name

        var isCancelled = false

        fun hasCameraPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
}



class ProgressAdapter(private val input: List<String>) : RecyclerView.Adapter<ProgressAdapter.ProgressViewHolder>() {
    private var isCompleted = false   // 👈 SINGLE STATE

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int
    ): ProgressViewHolder {
        val binding =
            ItemProgressBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ProgressViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ProgressViewHolder, position: Int) {
        holder.bind(position)
    }

    override fun getItemCount(): Int = input.size

    fun markAllCompleted() {
        isCompleted = true
        notifyDataSetChanged()
    }

    inner class ProgressViewHolder( private val binding: ItemProgressBinding): RecyclerView.ViewHolder(binding.root) {
        fun bind(position: Int) {
            val title = input[position]
            binding.apply {
                foodTitle.text = title
                foodProgress.visibility = if (isCompleted) View.GONE else View.VISIBLE
                foodIcon.visibility = if (isCompleted) View.VISIBLE else View.GONE
            }
        }
    }

}
