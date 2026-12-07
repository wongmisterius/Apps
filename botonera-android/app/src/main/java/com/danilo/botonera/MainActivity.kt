package com.danilo.botonera

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import com.danilo.botonera.databinding.ActivityMainBinding
import com.danilo.botonera.databinding.DialogSoundBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.CornerFamily
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repo: SoundRepository
    private val player = SoundPlayer()
    private val buttons = mutableListOf<SoundButton>()
    private lateinit var adapter: SoundAdapter

    // Estado del diálogo abierto (para recibir el resultado del selector de archivos)
    private var pendingUri: Uri? = null
    private var dialogBinding: DialogSoundBinding? = null

    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        pendingUri = uri
        dialogBinding?.apply {
            fileName.text = repo.displayName(uri)
            pickButton.setText(R.string.change_mp3)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repo = SoundRepository(this)
        buttons += repo.load()

        binding.toolbar.inflateMenu(R.menu.main)
        binding.toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_stop) { player.stopAll(); true } else false
        }

        adapter = SoundAdapter(onClick = ::play, onLongClick = ::showOptions)
        val span = if (resources.configuration.screenWidthDp >= 600) 4 else 2
        binding.grid.layoutManager = GridLayoutManager(this, span)
        binding.grid.adapter = adapter

        binding.fab.setOnClickListener { showEditor(null) }
        refresh()
    }

    override fun onDestroy() {
        player.releaseAll()
        super.onDestroy()
    }

    private fun refresh() {
        adapter.items = buttons.toList()
        binding.empty.visibility = if (buttons.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun play(button: SoundButton) {
        try {
            player.play(button.id, repo.fileFor(button))
        } catch (e: Exception) {
            player.release(button.id)
            toast(getString(R.string.error_play, button.name))
        }
    }

    private fun showOptions(button: SoundButton) {
        MaterialAlertDialogBuilder(this)
            .setTitle(button.name)
            .setItems(arrayOf(getString(R.string.edit), getString(R.string.delete))) { _, which ->
                if (which == 0) showEditor(button) else confirmDelete(button)
            }
            .show()
    }

    private fun confirmDelete(button: SoundButton) {
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.confirm_delete, button.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                player.release(button.id)
                repo.deleteAudio(button.fileName)
                buttons.removeAll { it.id == button.id }
                repo.save(buttons)
                refresh()
            }
            .show()
    }

    /** Crea (editing == null) o edita un botón: nombre, MP3 y color. */
    private fun showEditor(editing: SoundButton?) {
        val db = DialogSoundBinding.inflate(layoutInflater)
        dialogBinding = db
        pendingUri = null
        var selectedColor = editing?.color ?: Palette.colors[buttons.size % Palette.colors.size]

        editing?.let {
            db.nameInput.setText(it.name)
            db.fileName.setText(R.string.current_file)
            db.pickButton.setText(R.string.change_mp3)
        }
        db.pickButton.setOnClickListener {
            pickAudio.launch(arrayOf("audio/mpeg", "audio/mp3", "audio/*"))
        }
        buildColorRow(db.colorRow, selectedColor) { selectedColor = it }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (editing == null) R.string.dialog_new_title else R.string.dialog_edit_title)
            .setView(db.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null) // se valida manualmente abajo
            .setOnDismissListener { dialogBinding = null; pendingUri = null }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = db.nameInput.text?.toString()?.trim().orEmpty()
                db.nameLayout.error = null
                if (name.isEmpty()) { db.nameLayout.error = getString(R.string.error_name); return@setOnClickListener }
                val uri = pendingUri
                if (editing == null && uri == null) { toast(getString(R.string.error_file)); return@setOnClickListener }

                val newFile = try {
                    uri?.let { repo.importAudio(it) }
                } catch (e: Exception) {
                    toast(getString(R.string.error_copy)); return@setOnClickListener
                }

                if (editing == null) {
                    buttons += SoundButton(UUID.randomUUID().toString(), name, newFile!!, selectedColor)
                } else {
                    if (newFile != null) {
                        player.release(editing.id)
                        repo.deleteAudio(editing.fileName)
                    }
                    val idx = buttons.indexOfFirst { it.id == editing.id }
                    if (idx >= 0) buttons[idx] = editing.copy(
                        name = name,
                        fileName = newFile ?: editing.fileName,
                        color = selectedColor,
                    )
                }
                repo.save(buttons)
                refresh()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun buildColorRow(row: LinearLayout, initial: Int, onPick: (Int) -> Unit) {
        val size = (36 * resources.displayMetrics.density).toInt()
        val margin = (6 * resources.displayMetrics.density).toInt()
        val swatches = mutableListOf<ShapeableImageView>()
        fun mark(selected: Int) = swatches.forEachIndexed { i, v ->
            v.strokeWidth = if (Palette.colors[i] == selected) 3 * resources.displayMetrics.density else 0f
        }
        Palette.colors.forEach { color ->
            val v = ShapeableImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = margin }
                setImageDrawable(ColorDrawable(color))
                shapeAppearanceModel = shapeAppearanceModel.toBuilder()
                    .setAllCorners(CornerFamily.ROUNDED, size / 2f).build()
                strokeColor = ColorStateList.valueOf(Color.WHITE)
                val pad = (2 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
                setOnClickListener { onPick(color); mark(color) }
            }
            swatches += v
            row.addView(v)
        }
        mark(initial)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
