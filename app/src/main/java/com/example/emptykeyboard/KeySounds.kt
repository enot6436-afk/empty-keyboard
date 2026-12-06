package com.example.emptykeyboard

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * Звуки нажатия клавиш.
 *
 * Все звуки синтезируются кодом ([KeySoundSynth]) при первом запуске, кешируются
 * в приватную папку приложения и один раз в фоне грузятся в [SoundPool]:
 * ввод символов никогда не ждёт ни генерации, ни загрузки. Звук вызывается
 * в том же кадре, что и ввод символа, — сам SoundPool асинхронный, ввод
 * не блокируется. Звук нажатия играет с высоким приоритетом, сэмплы короткие,
 * без тишины в начале, поэтому слышен сразу.
 *
 * Учитывается системный режим «без звука»: в беззвучном режиме и в режиме
 * вибрации звуки нажатий не играют. Сети здесь нет и не появляется.
 */
internal class KeySounds(private val context: Context) {

    companion object {
        private const val TAG = "KeySounds"

        /** Приватная папка с кешем звуков. */
        private const val DIR = "key_sounds"

        /** База имени своего звука из файла. */
        private const val CUSTOM_BASE = "custom"

        /** Свой звук больше этого размера не берём: SoundPool не рассчитан на длинные файлы. */
        private const val MAX_CUSTOM_BYTES = 8L * 1024 * 1024

        /** Свой звук играется с разной высотой: буква как есть, служебные ниже/выше. */
        private fun customRate(kind: KeySoundKind): Float = when (kind) {
            KeySoundKind.LETTER -> 1.0f
            KeySoundKind.SPACE -> 0.85f
            KeySoundKind.BACKSPACE -> 1.08f
            KeySoundKind.ENTER -> 0.75f
        }

        /**
         * Приоритет звука нажатия: отклик на касание важнее любых других
         * звуков пула и вытесняет их, если потоки закончились.
         */
        private const val PLAY_PRIORITY = 10

        private fun key(setId: String, kind: KeySoundKind): String = setId + ":" + kind.name

        /**
         * Готовые ключи сэмплов для всех наборов: на нажатии строки не
         * собираются, звук играет по готовому идентификатору.
         */
        private val sampleKeys: Map<String, Array<String>> = buildMap {
            val kinds = KeySoundSets.ALL_KINDS
            for (set in KeySoundSets.ALL) {
                this[set.id] = Array(kinds.size) { k -> key(set.id, kinds[k]) }
            }
            this[KeySoundSets.CUSTOM_ID] =
                Array(kinds.size) { k -> key(KeySoundSets.CUSTOM_ID, kinds[k]) }
        }
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "key-sounds").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val random = Random(SystemClock.uptimeMillis())

    /** Доступ к SoundPool и картам идентификаторов — из разных потоков. */
    private val lock = Any()
    private var pool: SoundPool? = null
    private val soundIds = HashMap<String, Int>()
    private val readyIds = HashSet<Int>()
    private var prepared = false

    @Volatile
    private var released = false

    private var enabled = true
    private var setId = KeySoundPrefs.DEFAULT_SET
    private var volume = 0.65f
    private var lettersOnly = false

    /** Настройки: главный выключатель «Звук клавиш», набор, громкость, «только буквы». */
    fun updateFromPrefs(prefs: SharedPreferences) {
        updateFromPrefs(
            enabled = prefs.getBoolean("sound", true),
            set = KeySoundSets.normalize(prefs.getString(KeySoundPrefs.SET, null)),
            volumePercent = prefs.getInt(KeySoundPrefs.VOLUME, KeySoundPrefs.DEFAULT_VOLUME),
            lettersOnly = prefs.getBoolean(KeySoundPrefs.LETTERS_ONLY, false)
        )
    }

    /**
     * Те же настройки из готового снимка: клавиатура читает их одним
     * `SharedPreferences.all`, а не четырьмя отдельными запросами.
     */
    fun updateFromPrefs(enabled: Boolean, set: String, volumePercent: Int, lettersOnly: Boolean) {
        synchronized(lock) {
            this.enabled = enabled
            setId = KeySoundSets.normalize(set)
            val percent = volumePercent.coerceIn(0, 100)
            volume = Math.pow(percent / 100.0, 1.35).toFloat()
            this.lettersOnly = lettersOnly
        }
    }

    /** Фоновая подготовка: генерация кеша и загрузка звуков в SoundPool. */
    fun preload() {
        executor.execute {
            try {
                ensurePrepared()
            } catch (t: Throwable) {
                Log.e(TAG, "preload failed", t)
            }
        }
    }

    /**
     * Звук нажатия. Вызывается сразу после ввода символа, в том же кадре;
     * не блокирует ввод. Каждый звук играет со случайной вариацией высоты ±5%.
     */
    fun play(kind: KeySoundKind, letterKey: Boolean) {
        if (released) return
        var sampleId = 0
        var rateBase = 1.0f
        synchronized(lock) {
            if (!enabled || volume <= 0f) return
            if (lettersOnly && !letterKey) return
            var set = setId
            var keys = sampleKeys[set]
            var sample: Int? = null
            if (keys != null) sample = soundIds[keys[kind.ordinal]]
            // Свой звук мог исчезнуть (очистили данные) — играем стандартный набор.
            if (sample == null && set == KeySoundSets.CUSTOM_ID) {
                set = KeySoundPrefs.DEFAULT_SET
                keys = sampleKeys[set]
                if (keys != null) sample = soundIds[keys[kind.ordinal]]
            }
            if (sample == null) return
            if (set == KeySoundSets.CUSTOM_ID) rateBase = customRate(kind)
            sampleId = sample
        }
        if (!isRingerNormal()) return
        val poolRef = synchronized(lock) { pool } ?: return
        if (!synchronized(lock) { readyIds.contains(sampleId) }) return
        try {
            poolRef.play(
                sampleId,
                volume,
                volume,
                PLAY_PRIORITY,
                0,
                (rateBase * pitchVariation()).coerceIn(0.5f, 2.0f)
            )
        } catch (t: Throwable) {
            Log.e(TAG, "play failed", t)
        }
    }

    /** Прослушивание набора на экране «Звуки»: звук буквы выбранного набора. */
    fun playPreview(set: String) {
        executor.execute {
            try {
                ensurePrepared()
            } catch (t: Throwable) {
                Log.e(TAG, "prepare failed", t)
            }
            if (released) return@execute
            val sampleId = synchronized(lock) {
                soundIds[key(set, KeySoundKind.LETTER)]
            } ?: return@execute
            waitForReady(sampleId)
            val vol = synchronized(lock) { volume.coerceAtLeast(0.15f) }
            val poolRef = synchronized(lock) { pool } ?: return@execute
            try {
                poolRef.play(sampleId, vol, vol, 1, 0, 1.0f)
            } catch (t: Throwable) {
                Log.e(TAG, "preview failed", t)
            }
        }
    }

    /** Есть ли свой звук из файла. */
    fun hasCustomSound(): Boolean = findCustomFile(soundsDir()) != null

    /** Имя файла своего звука (без каталога) или null. */
    fun customSoundName(): String? = findCustomFile(soundsDir())?.name

    /**
     * Копия выбранного файла в приватную папку (wav/mp3/ogg) и загрузка в SoundPool.
     * Результат приходит на главный поток.
     */
    fun importCustomSound(uri: Uri, onDone: (Boolean) -> Unit) {
        executor.execute {
            val ok = try {
                ensurePrepared()
                importInternal(uri)
            } catch (t: Throwable) {
                Log.e(TAG, "import failed", t)
                false
            }
            if (!released) mainHandler.post { onDone(ok) }
        }
    }

    fun release() {
        if (released) return
        released = true
        executor.shutdownNow()
        synchronized(lock) {
            pool?.release()
            pool = null
            soundIds.clear()
            readyIds.clear()
        }
    }

    // ------------------------------------------------------------------
    // Внутреннее.
    // ------------------------------------------------------------------

    /** Системный режим «без звука»: беззвучный и вибрация глушат звук нажатий. */
    private fun isRingerNormal(): Boolean = try {
        val am = audioManager ?: return true
        am.ringerMode == AudioManager.RINGER_MODE_NORMAL
    } catch (_: Throwable) {
        true
    }

    /** Случайная вариация высоты ±5%: одно и то же нажатие звучит чуть по-разному. */
    private fun pitchVariation(): Float = 1.0f + (random.nextFloat() * 0.1f - 0.05f)

    private fun soundsDir(): File = File(context.filesDir, DIR)

    /** Генерация кеша (один раз) и загрузка всех звуков в SoundPool. */
    private fun ensurePrepared() {
        synchronized(lock) {
            if (prepared) return
            if (released) return
        }
        val dir = soundsDir()
        if (!dir.isDirectory) dir.mkdirs()
        val versionFile = File(dir, "version")
        val versionOk = try {
            versionFile.isFile && versionFile.readText().trim() == KeySoundSynth.VERSION.toString()
        } catch (_: Throwable) {
            false
        }
        if (!versionOk) {
            for (set in KeySoundSets.ALL) {
                for (kind in KeySoundSets.ALL_KINDS) {
                    val file = File(dir, KeySoundSynth.fileName(set.id, kind))
                    try {
                        KeySoundSynth.writeWav(file, KeySoundSynth.generate(set.id, kind))
                    } catch (t: Throwable) {
                        Log.e(TAG, "synth failed for " + set.id, t)
                    }
                }
            }
            try {
                versionFile.writeText(KeySoundSynth.VERSION.toString())
            } catch (t: Throwable) {
                Log.e(TAG, "version write failed", t)
            }
        }
        val newPool = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
        newPool.setOnLoadCompleteListener { _, sampleId, status ->
            synchronized(lock) {
                if (status == 0) {
                    readyIds.add(sampleId)
                } else {
                    soundIds.entries.removeAll { it.value == sampleId }
                }
            }
        }
        synchronized(lock) {
            // Пул меняется целиком: готовность прошлых загрузок неактуальна.
            readyIds.clear()
        }
        val loaded = HashMap<String, Int>()
        for (set in KeySoundSets.ALL) {
            for (kind in KeySoundSets.ALL_KINDS) {
                val file = File(dir, KeySoundSynth.fileName(set.id, kind))
                if (!file.isFile) continue
                try {
                    loaded[key(set.id, kind)] = newPool.load(file.absolutePath, 1)
                } catch (t: Throwable) {
                    Log.e(TAG, "load failed for " + set.id, t)
                }
            }
        }
        val customFile = findCustomFile(dir)
        if (customFile != null) {
            try {
                val customId = newPool.load(customFile.absolutePath, 1)
                for (kind in KeySoundSets.ALL_KINDS) {
                    loaded[key(KeySoundSets.CUSTOM_ID, kind)] = customId
                }
            } catch (t: Throwable) {
                Log.e(TAG, "custom load failed", t)
            }
        }
        synchronized(lock) {
            if (released) {
                newPool.release()
                return
            }
            soundIds.clear()
            soundIds.putAll(loaded)
            pool?.release()
            pool = newPool
            prepared = true
        }
    }

    private fun waitForReady(sampleId: Int) {
        val deadline = SystemClock.uptimeMillis() + 2000
        while (SystemClock.uptimeMillis() < deadline) {
            if (released) return
            if (synchronized(lock) { readyIds.contains(sampleId) }) return
            Thread.sleep(20)
        }
    }

    /** Копирование своего звука в приватную папку и подгрузка в SoundPool. */
    private fun importInternal(uri: Uri): Boolean {
        val dir = soundsDir()
        val extension = customExtension(uri)
        val temp = File(dir, CUSTOM_BASE + ".tmp")
        val target = File(dir, "$CUSTOM_BASE.$extension")
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (t: Throwable) {
            Log.e(TAG, "open failed", t)
            null
        } ?: return false
        input.use { stream ->
            FileOutputStream(temp).use { output ->
                var total = 0L
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_CUSTOM_BYTES) {
                        temp.delete()
                        return false
                    }
                    output.write(buffer, 0, read)
                }
                if (total == 0L) {
                    temp.delete()
                    return false
                }
            }
        }
        // Убираем прошлые варианты своего звука с другими расширениями.
        for (other in dir.listFiles().orEmpty()) {
            if (other.isFile && other.name.startsWith("$CUSTOM_BASE.") &&
                other.name != temp.name && other.name != target.name
            ) {
                other.delete()
            }
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            return false
        }
        val poolRef = synchronized(lock) { pool } ?: return true
        val newId = try {
            poolRef.load(target.absolutePath, 1)
        } catch (t: Throwable) {
            Log.e(TAG, "custom reload failed", t)
            return true
        }
        synchronized(lock) {
            for (kind in KeySoundSets.ALL_KINDS) {
                val old = soundIds[key(KeySoundSets.CUSTOM_ID, kind)]
                if (old != null && old != newId) {
                    readyIds.remove(old)
                    try {
                        poolRef.unload(old)
                    } catch (_: Throwable) {
                    }
                }
                soundIds[key(KeySoundSets.CUSTOM_ID, kind)] = newId
            }
        }
        return true
    }

    private fun customExtension(uri: Uri): String {
        val name = queryDisplayName(uri)
        val ext = name?.substringAfterLast('.', "")?.lowercase()
        if (ext == "wav" || ext == "mp3" || ext == "ogg") return ext
        return when (context.contentResolver.getType(uri)) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/ogg", "application/ogg" -> "ogg"
            else -> "wav"
        }
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else {
                null
            }
        }
    } catch (_: Throwable) {
        null
    }

    private fun findCustomFile(dir: File): File? {
        val files = dir.listFiles() ?: return null
        for (file in files) {
            if (file.isFile && file.name.startsWith("$CUSTOM_BASE.") &&
                !file.name.endsWith(".tmp")
            ) {
                return file
            }
        }
        return null
    }
}
