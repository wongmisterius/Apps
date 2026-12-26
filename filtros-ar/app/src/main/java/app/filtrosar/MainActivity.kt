package app.filtrosar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.filtrosar.filters.ArFilter
import app.filtrosar.render.FilterRenderer
import app.filtrosar.tracking.FrameAnalyzer
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var surface: GLSurfaceView
    private lateinit var status: TextView
    private lateinit var analyzer: FrameAnalyzer
    private val renderer = FilterRenderer()
    private val io = Executors.newSingleThreadExecutor()
    private val chips = HashMap<ArFilter, TextView>()

    private var camera: ProcessCameraProvider? = null
    private var front = false
    private var petsLoading = true
    private var facesVisible = false

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else showPermissionNeeded()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        savedInstanceState?.let {
            front = it.getBoolean("front")
            renderer.filter = ArFilter.valueOf(it.getString("filter")!!)
        }
        analyzer = FrameAnalyzer(
            this,
            onPetsReady = { ok ->
                runOnUiThread {
                    petsLoading = false
                    if (!ok) toast(R.string.error_mascotas)
                    updateStatus()
                }
            },
            onFrame = { frame ->
                renderer.submit(frame)
                surface.requestRender()
                val visible = frame.faces.isNotEmpty()
                runOnUiThread {
                    if (visible != facesVisible) {
                        facesVisible = visible
                        updateStatus()
                    }
                }
            },
        )
        buildUi()
        select(renderer.filter)
        if (hasPermission()) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun showPermissionNeeded() {
        status.setText(R.string.sin_permiso)
        status.visibility = View.VISIBLE
        status.setOnClickListener {
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                permission.launch(Manifest.permission.CAMERA)
            } else {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }
    }

    private fun startCamera() {
        status.setOnClickListener(null)
        status.isClickable = false
        updateStatus()
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (isDestroyed) return@addListener
            try {
                camera = future.get()
                bindCamera()
            } catch (e: Exception) {
                cameraFailed(e)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {
        val provider = camera ?: return
        val wanted = selector(front)
        if (!provider.hasCamera(wanted)) front = !front
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    ).build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .build()
        provider.unbindAll()
        analyzer.mirrored = front
        analysis.setAnalyzer(analyzer.executor, analyzer)
        provider.bindToLifecycle(this, selector(front), analysis)
    }

    private fun selector(front: Boolean) =
        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    private fun flipCamera() {
        if (camera == null) return
        front = !front
        try {
            bindCamera()
        } catch (e: Exception) {
            cameraFailed(e)
        }
    }

    private fun cameraFailed(e: Exception) {
        Log.e("MainActivity", "Cámara", e)
        toast(R.string.error_camara)
    }

    private fun takePhoto() {
        renderer.requestPhoto { photo ->
            io.execute {
                val message = try {
                    PhotoSaver.save(contentResolver, photo ?: throw IOException("Sin imagen"))
                    R.string.foto_guardada
                } catch (e: IOException) {
                    Log.e("MainActivity", "Foto", e)
                    R.string.error_foto
                }
                runOnUiThread { toast(message) }
            }
        }
        surface.requestRender()
    }

    private fun select(filter: ArFilter) {
        renderer.filter = filter
        analyzer.enabled = filter.warp != null
        chips.forEach { (f, chip) ->
            chip.isSelected = f == filter
            chip.background = rounded(if (f == filter) 0xFFFFD54F.toInt() else 0x80000000.toInt(), 24)
            chip.setTextColor(if (f == filter) Color.BLACK else Color.WHITE)
        }
        updateStatus()
        surface.requestRender()
    }

    private fun updateStatus() {
        if (!hasPermission()) return
        status.visibility = if (renderer.filter.warp == null || facesVisible) View.GONE else View.VISIBLE
        status.setText(if (petsLoading) R.string.cargando else R.string.buscando)
    }

    private fun buildUi() {
        surface = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setPreserveEGLContextOnPause(true)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            background = rounded(0x99000000.toInt(), 20)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val filters = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), 0) }
        for (filter in ArFilter.entries) {
            val chip = TextView(this).apply {
                text = "${filter.emoji}  ${getString(filter.label)}"
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(18), 0, dp(18), 0)
                setOnClickListener { select(filter) }
            }
            chips[filter] = chip
            filters.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        val carousel = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(filters)
        }
        val shutter = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(6), 0xFFBDBDBD.toInt())
            }
            contentDescription = getString(R.string.tomar_foto)
            setOnClickListener { takePhoto() }
        }
        val flip = ImageButton(this).apply {
            setImageResource(R.drawable.ic_flip)
            background = rounded(0x80000000.toInt(), 28)
            contentDescription = getString(R.string.cambiar_camara)
            setOnClickListener { flipCamera() }
        }
        val buttons = FrameLayout(this).apply {
            addView(shutter, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
            addView(flip, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = dp(32) })
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(carousel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, dp(76)).apply { setMargins(0, dp(20), 0, dp(24)) })
        }
        val overlay = FrameLayout(this).apply {
            addView(status, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(24), dp(16), dp(24), 0) })
            addView(controls, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
        ViewCompat.setOnApplyWindowInsetsListener(overlay) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(FrameLayout(this).apply {
            addView(surface)
            addView(overlay)
        })
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        surface.onResume()
        // Al volver de Ajustes con el permiso recién concedido.
        if (camera == null && hasPermission()) startCamera()
    }

    override fun onPause() {
        surface.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("front", front)
        outState.putString("filter", renderer.filter.name)
    }

    override fun onDestroy() {
        camera?.unbindAll()
        analyzer.close()
        io.shutdown()
        super.onDestroy()
    }
}
