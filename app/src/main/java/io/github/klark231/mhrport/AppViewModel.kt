package io.github.klark231.mhrport

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.klark231.mhrport.core.Porter
import io.github.klark231.mhrport.core.PortException
import io.github.klark231.mhrport.core.Weapons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.Locale

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    val weapons: Weapons by lazy { app.assets.open("weapons.txt").use { Weapons.load(it) } }

    /** which weapon_names.txt column the names come from, -1 English; bumps namesVersion when it changes */
    private var namesColumn = -1
    var namesVersion by mutableIntStateOf(0)
        private set

    /**
     * Weapon names follow the language the screen is in (the activity's resources, not the app's: the per-app
     * language changes them without a new ViewModel). Spanish: Spain's names for es / es-ES, Latin American
     * ones for any other region.
     */
    fun useNamesFor(lang: String, locale: Locale) {
        val col = when (lang) {
            "es" -> if (locale.country.isEmpty() || locale.country == "ES") 0 else 1
            "zh-CN" -> 2
            "zh-TW" -> 3
            else -> -1
        }
        if (col == namesColumn) return
        namesColumn = col
        val app = getApplication<Application>()
        try {
            if (col < 0) weapons.clearNames()
            else app.assets.open("weapon_names.txt").use { weapons.loadNames(it, col) }
        } catch (_: IOException) {
            weapons.clearNames()  // built without the names file: English
        }
        namesVersion++
    }
    private val main = Handler(Looper.getMainLooper())

    // ---- settings ----
    var theme by mutableIntStateOf(prefs.theme)
        private set
    var dynamic by mutableStateOf(prefs.dynamic)
        private set
    var limit2k by mutableStateOf(prefs.limit2k)
        private set
    /** bumped when the background photo changes, so it's loaded again */
    var backgroundVersion by mutableIntStateOf(0)
        private set

    fun updateTheme(v: Int) { theme = v; prefs.theme = v }
    fun updateDynamic(v: Boolean) { dynamic = v; prefs.dynamic = v }
    fun updateLimit2k(v: Boolean) { limit2k = v; prefs.limit2k = v }

    // ---- the mod ----
    var modName by mutableStateOf<String?>(null)
        private set
    var modBytes by mutableStateOf(0L)
        private set
    var reading by mutableStateOf(false)
        private set
    var analysis by mutableStateOf<Porter.Analysis?>(null)
        private set
    var openError by mutableStateOf<Msg?>(null)
        private set
    private var mod: Porter.Mod? = null

    // ---- options ----
    var variant by mutableStateOf("")          // "" main files only
    var source by mutableStateOf<Porter.WeaponDir?>(null)
    var target by mutableStateOf<Weapons.Model?>(null)
    var dropPrefab by mutableStateOf(prefs.dropPrefab)
    var patch by mutableIntStateOf(prefs.patch)

    val outName: String get() = String.format(Locale.ROOT, "re_chunk_000.pak.patch_%03d.pak", patch.coerceIn(0, 999))

    // ---- converting ----
    enum class Phase { IDLE, RUNNING, DONE, FAILED }

    var phase by mutableStateOf(Phase.IDLE)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var progressText by mutableStateOf("")
        private set
    val log = mutableStateListOf<Msg>()
    var error by mutableStateOf<Msg?>(null)
        private set
    var result by mutableStateOf<File?>(null)
        private set
    var resultCount by mutableIntStateOf(0)
        private set
    var saved by mutableStateOf(false)
        private set
    private var running: Porter.Mod? = null

    val busy: Boolean get() = reading || phase == Phase.RUNNING

    private val cache get() = getApplication<Application>().cacheDir
    private val work get() = File(cache, "work").apply { mkdirs() }

    init {
        // what an earlier run left behind (killed halfway)
        for (d in listOf("work", "in", "out")) Porter.deleteTree(File(cache, d))
    }

    /** The source type's name ("Lance") for the detected weapon, if the list knows it */
    fun typeOf(w: Porter.WeaponDir?): Weapons.Type? = w?.let { weapons.byFolder(it.type) }

    /** The types a target can be: the mod's own, and the ones a move between types supports */
    fun targetTypes(): List<Weapons.Type> {
        val own = typeOf(source) ?: return emptyList()
        val out = mutableListOf(own)
        for (name in Porter.CROSS_TYPES.keys) {
            if (name == own.name || !Porter.crossSupported(source!!.type, name)) continue
            weapons.type(name)?.let { out += it }
        }
        return out
    }

    fun isCross(m: Weapons.Model?): Boolean = m != null && typeOf(source)?.name != m.type

    fun open(uri: Uri) {
        if (busy) return
        val app = getApplication<Application>()
        closeMod()
        reading = true
        openError = null
        modName = displayName(uri)
        viewModelScope.launch(Dispatchers.IO) {
            val input = File(cache, "in").apply { mkdirs() }.let { File(it, "mod.bin") }
            try {
                val size = app.contentResolver.openInputStream(uri)?.use { i ->
                    input.outputStream().use { o -> i.copyTo(o, 1 shl 16) }
                } ?: throw IOException("can't open it")
                val m = Porter.open(input, work)
                val a = m.analysis()
                main.post {
                    mod = m
                    modBytes = size
                    analysis = a
                    variant = ""
                    source = if (a.weapons.size >= 1) a.weapons[0] else null
                    target = null
                    patch = prefs.patch  // a new mod gets the next free number
                    // prefabs there: dropping them is what works on the Switch (custom models move with it)
                    dropPrefab = if (a.prefabs > 0) true else prefs.dropPrefab
                    reading = false
                }
            } catch (e: PortException) {
                failOpen(Msg(e.key, e.args))
            } catch (e: IOException) {
                failOpen(Msg("open_failed", arrayOf(e.message ?: e.toString())))
            } catch (e: OutOfMemoryError) {
                failOpen(Msg("err_memory"))
            } finally {
                input.delete()
            }
        }
    }

    private fun failOpen(m: Msg) = main.post {
        openError = m
        analysis = null
        reading = false
    }

    private fun displayName(uri: Uri): String {
        val r = getApplication<Application>().contentResolver
        try {
            r.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        } catch (_: RuntimeException) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "mod"
    }

    fun clearMod() {
        if (busy) return
        closeMod()
        modName = null
        analysis = null
        openError = null
    }

    private fun closeMod() {
        val m = mod
        mod = null
        resetResult()
        if (m != null) viewModelScope.launch(Dispatchers.IO) { m.close() }
    }

    fun resetResult() {
        if (phase == Phase.RUNNING) return
        phase = Phase.IDLE
        log.clear()
        error = null
        result?.delete()
        result = null
        saved = false
        progress = 0f
    }

    fun convert() {
        val m = mod ?: return
        if (busy) return
        resetResult()
        phase = Phase.RUNNING
        prefs.dropPrefab = dropPrefab
        prefs.patch = patch
        val o = Porter.Options().apply {
            dstId = target?.number
            dstType = target?.type
            srcId = if ((analysis?.weapons?.size ?: 0) > 1) source?.id else null
            dropPrefab = this@AppViewModel.dropPrefab
            variant = this@AppViewModel.variant
            maxDim = if (limit2k) 2048 else 0
        }
        val out = File(File(cache, "out").apply { mkdirs() }, outName)
        m.cancelled = false
        running = m
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val n = m.port(o, out, work,
                    { key, args -> main.post { log += Msg(key, args) } },
                    { done, total ->
                        main.post {
                            progress = if (total == 0) 1f else done.toFloat() / total
                            progressText = "$done / $total"
                        }
                    })
                main.post {
                    result = out
                    resultCount = n
                    phase = Phase.DONE
                }
            } catch (e: PortException) {
                fail(out, Msg(e.key, e.args))
            } catch (e: IOException) {
                fail(out, Msg("err_io", arrayOf(e.message ?: e.toString())))
            } catch (e: OutOfMemoryError) {
                fail(out, Msg("err_memory"))
            } finally {
                running = null
            }
        }
    }

    private fun fail(out: File, m: Msg) {
        out.delete()
        main.post {
            error = m
            phase = Phase.FAILED
        }
    }

    fun stop() {
        running?.cancelled = true
    }

    /** Writes the .pak where the user chose; the next patch number is suggested after it */
    fun save(uri: Uri, done: (Msg?) -> Unit) {
        val f = result ?: return
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val err = try {
                app.contentResolver.openOutputStream(uri, "wt")?.use { o -> f.inputStream().use { it.copyTo(o, 1 shl 16) } }
                    ?: throw IOException("can't write there")
                null
            } catch (e: Exception) {
                Msg("save_failed", arrayOf(e.message ?: e.toString()))
            }
            main.post {
                if (err == null) {
                    saved = true
                    if (prefs.patch <= patch) prefs.patch = patch + 1
                }
                done(err)
            }
        }
    }

    fun shareIntent(): Intent? {
        val f = result ?: return null
        val app = getApplication<Application>()
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", f)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), f.name)
    }

    // ---- background photo ----

    fun setBackground(uri: Uri?, failed: (Msg) -> Unit) {
        val app = getApplication<Application>()
        if (uri == null) {
            prefs.background.delete()
            backgroundVersion++
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val r = app.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
                val bmp = r.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: throw IOException("bad image")
                val rotation = try {
                    r.openInputStream(uri)?.use {
                        when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                            else -> 0f
                        }
                    } ?: 0f
                } catch (_: Exception) {
                    0f
                }
                val upright = if (rotation == 0f) bmp
                else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation) }, true)
                prefs.background.outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                main.post { backgroundVersion++ }
            } catch (e: Exception) {
                main.post { failed(Msg("photo_failed", arrayOf(e.message ?: e.toString()))) }
            }
        }
    }

    override fun onCleared() {
        mod?.close()
        super.onCleared()
    }
}
