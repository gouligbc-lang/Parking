package com.parking.receipt

import android.app.AlertDialog
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.print.PrintHelper
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("setup", MODE_PRIVATE) }
    private val photo by lazy { File(cacheDir, "plate.jpg") }
    private fun uri(f: File) = FileProvider.getUriForFile(this, "com.parking.receipt.files", f)

    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) readPlate()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val ready = prefs.contains("area")
        if (ready) home() else setup()
        if (ready && state == null) openCamera()
    }

    private fun openCamera() {
        try { camera.launch(uri(photo)) }
        catch (e: Exception) { toast("Could not open the camera") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun screen(vararg views: View) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            views.forEach { addView(it) }
        }
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { action() }
    }

    private fun field(label: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT) =
        EditText(this).apply { hint = label; inputType = type; setText(value) }

    private fun setup() {
        val area = field("Parking area, e.g. Cubbon Park", "")
        val bike = field("Bike charge (Rs)", "30", InputType.TYPE_CLASS_NUMBER)
        val car = field("Car charge (Rs)", "60", InputType.TYPE_CLASS_NUMBER)
        val title = TextView(this).apply { text = "Set up your parking area"; textSize = 22f }
        screen(title, area, bike, car, button("Save and open camera") {
            val name = area.text.toString().trim()
            val b = bike.text.toString().toIntOrNull()
            val c = car.text.toString().toIntOrNull()
            if (name.isEmpty() || b == null || c == null) toast("Fill in all three fields")
            else {
                prefs.edit().putString("area", name).putInt("BIKE", b).putInt("CAR", c).apply()
                home()
                openCamera()
            }
        })
    }

    private fun home() = screen(button("Photograph number plate") { openCamera() })

    private fun readPlate() {
        val image = try { InputImage.fromFilePath(this, uri(photo)) }
            catch (e: Exception) { toast("Could not read the photo"); return }
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(image)
            .addOnSuccessListener { confirm(findPlate(it.text)) }
            .addOnFailureListener { confirm("") }
    }

    // Joins lines first, because bike plates are usually split over two rows
    private fun findPlate(raw: String): String {
        val s = raw.uppercase().replace("IND", "").replace(Regex("[^A-Z0-9]"), "")
        return Regex("[A-Z]{2}\\d{1,2}[A-Z]{0,3}\\d{4}|\\d{2}BH\\d{4}[A-Z]{1,2}").find(s)?.value ?: ""
    }

    private fun confirm(plate: String) {
        val input = field("Vehicle number", plate,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        fun make(type: String) {
            val number = input.text.toString().trim().uppercase()
            if (number.isEmpty()) { toast("No vehicle number. Take the photo again."); return }
            receipt(number, type)
        }
        AlertDialog.Builder(this)
            .setTitle(if (plate.isEmpty()) "Type the number" else "Check the number")
            .setView(input)
            .setPositiveButton("Bike") { _, _ -> make("BIKE") }
            .setNegativeButton("Car") { _, _ -> make("CAR") }
            .setNeutralButton("Retake") { _, _ -> openCamera() }
            .show()
    }

    private fun receipt(number: String, type: String) {
        val now = Date()
        fun time(p: String) = SimpleDateFormat(p, Locale.US).format(now)
        val stars = "*".repeat(30)
        // text to size
        val lines = listOf(
            prefs.getString("area", "")!! to 44f, "Entry Receipt" to 32f, "0-6 Hr" to 30f,
            "CASH" to 42f, stars to 26f,
            "Ticket No #: ${time("yyMMddHHmmssSSS")}" to 28f,
            "Vehicle Type: $type" to 36f, "Vehicle #: $number" to 36f,
            "In: ${time("dd-MM-yy HH:mm:ss")}" to 36f,
            "Total Charges" to 42f, "Rs ${prefs.getInt(type, 0)}/-" to 42f,
            "We are not responsible for your" to 24f, "valuables" to 24f,
            "We are not responsible for the" to 24f, "vehicle before and after the" to 24f,
            "working hours 7am to 8 pm" to 24f, stars to 26f
        )
        // 576 px matches the print width of common 80 mm thermal printers
        val height = lines.sumOf { (it.second * 1.5f).toInt() } + 60
        val bmp = Bitmap.createBitmap(576, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp).apply { drawColor(Color.WHITE) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER; color = Color.BLACK
        }
        var y = 20f
        for ((text, size) in lines) {
            y += size * 1.5f
            paint.textSize = size
            val w = paint.measureText(text)
            if (w > 550) paint.textSize = size * 550 / w
            canvas.drawText(text, 288f, y, paint)
        }
        val view = ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true }
        screen(view,
            button("Print") { PrintHelper(this).apply { scaleMode = PrintHelper.SCALE_MODE_FIT }.printBitmap("Receipt $number", bmp) },
            button("Share") { share(bmp) },
            button("Next vehicle") { home(); openCamera() })
    }

    private fun share(bmp: Bitmap) {
        val file = File(cacheDir, "receipt.png")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val send = Intent(Intent.ACTION_SEND).setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Share receipt"))
    }
}
