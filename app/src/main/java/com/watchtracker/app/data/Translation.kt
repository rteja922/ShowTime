package com.watchtracker.app.data

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Turns any non-English title / description into English.
 *
 * TVDB and TMDB are global, community-edited databases - plenty of shows and movies only have a
 * title/synopsis in their original language. Anime is the worst case (romaji or English title,
 * Japanese synopsis), but every language shows up: Korean and Chinese dramas, Telugu / Tamil /
 * Malayalam / Hindi films, Spanish / French / German / Turkish series, Russian and Arabic
 * titles, and so on.
 *
 * Sources, best first (callers add the first two - see TvdbClient.anglicize and
 * Repository.englishFallbackOverview):
 *   1. TVDB's own official English translation record - human-written.
 *   2. TMDB's English synopsis - human-written.
 *   3. On-device ML Kit translation - free, offline after a one-time ~30MB model per language,
 *      but only covers 59 languages.
 *   4. A last-resort online translator for the languages (3) has no model for - Malayalam,
 *      Punjabi, Nepali, Sinhala, Serbian, Armenian, Burmese and the like. See [onlineTranslate].
 *
 * Everything is best-effort: if a step fails the original text is kept rather than throwing.
 *
 * Titles and descriptions are detected differently on purpose:
 *  - TITLES use conservative detection. A short Latin-script title like "Kimetsu no Yaiba" is
 *    easily misread as some unrelated language, and "translating" it would replace a perfectly
 *    good romanized title with nonsense - so only titles clearly in another script are touched.
 *  - DESCRIPTIONS are long enough for language ID to be reliable, so they get the thorough
 *    path (and are checked line by line, so a description that is half English and half
 *    original-language is still caught).
 */
object AutoTranslator {

    @Volatile private var cachedLanguageIdentifier: LanguageIdentifier? = null
    @Volatile private var languageIdentifierInitFailed = false
    private val languageIdentifierLock = Any()

    private fun Throwable.rethrowIfFatal() {
        when (this) {
            is CancellationException, is OutOfMemoryError, is StackOverflowError -> throw this
        }
    }

    private fun getLanguageIdentifier(): LanguageIdentifier? {
        if (languageIdentifierInitFailed) return null
        cachedLanguageIdentifier?.let { return it }
        return synchronized(languageIdentifierLock) {
            if (languageIdentifierInitFailed) return@synchronized null
            cachedLanguageIdentifier?.let { return@synchronized it }
            try {
                LanguageIdentification.getClient().also { cachedLanguageIdentifier = it }
            } catch (t: Throwable) {
                t.rethrowIfFatal()
                languageIdentifierInitFailed = true
                null
            }
        }
    }

    // One Translator per source language, reused for the life of the process.
    private val translators = java.util.concurrent.ConcurrentHashMap<String, Translator>()
    private val translatorsLock = Mutex()

    // Language -> time before which a failed model download isn't retried. A short cooldown, NOT
    // a permanent block (the old version never retried a language after one failure, so a single
    // flaky download disabled e.g. Japanese until the app was force-stopped).
    private val downloadRetryAfter = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val DOWNLOAD_RETRY_COOLDOWN_MS = 2 * 60 * 1000L

    // Small cache of finished translations, so the re-fetch that happens on every open of a
    // show doesn't pay for the same translation twice.
    private val cache: MutableMap<String, String> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 1024
        }
    )

    // Latin-script descriptions at least this long get the thorough language-ID path.
    private const val AGGRESSIVE_MIN_LENGTH = 15

    // ---------------------------------------------------------------------------------------
    // Script analysis
    // ---------------------------------------------------------------------------------------

    // Scripts used by exactly one language we care about, so the script alone settles it - no
    // model needed, and it works on short titles where language ID tends to answer "unknown".
    private val SCRIPT_LANGUAGES: List<Pair<IntRange, String>> = listOf(
        0x0980..0x09FF to "bn", 0x0A00..0x0A7F to "pa", 0x0A80..0x0AFF to "gu", 0x0B00..0x0B7F to "or",
        0x0B80..0x0BFF to "ta", 0x0C00..0x0C7F to "te", 0x0C80..0x0CFF to "kn", 0x0D00..0x0D7F to "ml",
        0x0D80..0x0DFF to "si", 0x0E00..0x0E7F to "th", 0x0E80..0x0EFF to "lo", 0x1000..0x109F to "my",
        0x10A0..0x10FF to "ka", 0x1200..0x137F to "am", 0x1780..0x17FF to "km", 0x0370..0x03FF to "el",
        0x1F00..0x1FFF to "el", 0x0590..0x05FF to "he", 0x0530..0x058F to "hy"
    )

    private class ScriptCounts {
        var latin = 0; var kana = 0; var hangul = 0; var han = 0; var other = 0
        var devanagari = 0; var arabic = 0; var cyrillic = 0
        val byLanguage = HashMap<String, Int>()
        val total get() = latin + kana + hangul + han + other
    }

    // Plain code-point ranges rather than Character.UnicodeScript, which needs API 24+.
    private fun scriptCounts(text: String): ScriptCounts {
        val c = ScriptCounts()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            when (cp) {
                in 0x3040..0x30FF, in 0x31F0..0x31FF, in 0xFF66..0xFF9F -> c.kana++
                in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> c.hangul++
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF, in 0x20000..0x2A6DF, in 0xF900..0xFAFF -> c.han++
                in 0x0041..0x024F, in 0x1E00..0x1EFF -> c.latin++
                else -> {
                    c.other++
                    when (cp) {
                        in 0x0900..0x097F -> c.devanagari++
                        in 0x0600..0x06FF, in 0x0750..0x077F, in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> c.arabic++
                        in 0x0400..0x04FF -> c.cyrillic++
                        else -> SCRIPT_LANGUAGES.firstOrNull { cp in it.first }?.let { (_, lang) ->
                            c.byLanguage[lang] = (c.byLanguage[lang] ?: 0) + 1
                        }
                    }
                }
            }
        }
        return c
    }

    // ---------------------------------------------------------------------------------------
    // Language detection
    // ---------------------------------------------------------------------------------------

    // ML Kit's identifier and translator don't always agree on a code for the same language.
    private val LANGUAGE_ALIASES = mapOf(
        "iw" to "he", "fil" to "tl", "in" to "id", "ji" to "yi", "jw" to "jv", "nb" to "no", "nn" to "no"
    )

    /** Normalizes an ML Kit language tag to a base language code, or null if the text is
     *  English / unknown / *romanized* ("ja-Latn" etc: Japanese written in Latin letters, which
     *  no translator can usefully handle). */
    private fun normalizeTag(tag: String?): String? {
        if (tag.isNullOrBlank() || tag == "und") return null
        if (tag.contains("-Latn", ignoreCase = true)) return null
        val base = tag.substringBefore('-').lowercase()
        if (base == "en") return null
        return LANGUAGE_ALIASES[base] ?: base
    }

    private suspend fun identifyWithMlKit(text: String, aggressive: Boolean): String? {
        val identifier = getLanguageIdentifier() ?: return null
        val code = try {
            identifier.identifyLanguage(text).await()
        } catch (t: Throwable) {
            t.rethrowIfFatal()
            return null
        }
        if (code != "und" || !aggressive) return code
        // "und" = nothing cleared the default confidence bar, common for a synopsis that mixes
        // a few names into otherwise-foreign text. Take the best ranked candidate instead of
        // giving up and leaving the original-language text in place.
        return try {
            identifier.identifyPossibleLanguages(text).await()
                .filter { it.languageTag != "und" && it.confidence >= 0.4f }
                .maxByOrNull { it.confidence }
                ?.languageTag
        } catch (t: Throwable) {
            t.rethrowIfFatal()
            null
        }
    }

    /** The language [text] (one line) is written in, as a base code - or null if it's English,
     *  can't be classified, or is romanized. "auto" means "clearly not English but the language
     *  is ambiguous" (shared Arabic / Cyrillic scripts) and is only usable by the online
     *  fallback. Importantly this returns a language even when no on-device model exists for
     *  it - the old version collapsed that case into "English" and skipped the text. */
    private suspend fun detectForeign(text: String, aggressive: Boolean): String? {
        if (text.isBlank()) return null
        val counts = scriptCounts(text)
        if (counts.total == 0) return null

        val nonLatinShare = (counts.total - counts.latin).toDouble() / counts.total
        if (nonLatinShare >= 0.3) {
            if (counts.kana > 0) return "ja"
            if (counts.hangul > 0 && counts.hangul >= counts.han) return "ko"
            val dominant = counts.byLanguage.maxByOrNull { it.value }
            if (dominant != null && dominant.value.toDouble() / counts.total >= 0.3) return dominant.key

            normalizeTag(identifyWithMlKit(text, aggressive = true))?.let { return it }
            return when {
                counts.han > 0 && counts.hangul == 0 && counts.other == 0 -> "zh"
                counts.devanagari >= counts.total * 0.3 -> "hi"
                counts.arabic + counts.cyrillic >= counts.total * 0.3 -> "auto"
                else -> null
            }
        }
        // Conservative title mode: only translate titles clearly in another script.
        // Running ML Kit on short Latin-script titles (e.g. "Más") misclassifies them and
        // triggers unwanted model downloads.
        if (!aggressive) return null
        return normalizeTag(identifyWithMlKit(text, text.length >= AGGRESSIVE_MIN_LENGTH))
    }

    // ---------------------------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------------------------

    /** True if a *title* looks like English (or can't be classified - the safe default). */
    suspend fun isEnglish(text: String): Boolean = withContext(Dispatchers.Default) {
        try {
            detectForeign(text, aggressive = false) == null
        } catch (t: Throwable) {
            t.rethrowIfFatal()
            true
        }
    }

    /** True if a *description* is English throughout. Checked line by line, so one foreign
     *  paragraph is enough to say no - even when the rest is English (bilingual descriptions
     *  used to read as English overall and never got translated). */
    suspend fun isEnglishDescription(text: String): Boolean = withContext(Dispatchers.Default) {
        try {
            text.split("\n").none { it.isNotBlank() && detectForeign(it, aggressive = true) != null }
        } catch (t: Throwable) {
            t.rethrowIfFatal()
            true
        }
    }

    /** Translates a *title* to English if it's clearly in another language. Unchanged if it's
     *  already English, blank, or translation fails. [allowOnline] lets it use the online
     *  fallback for languages without an on-device model (leave off for bulk lists). */
    suspend fun translateToEnglish(text: String?, allowOnline: Boolean = true): String? =
        translate(text, aggressive = false, allowOnline = allowOnline)

    /** Translates a *description* to English. Same fallback behavior. */
    suspend fun translateDescription(text: String?, allowOnline: Boolean = true): String? =
        translate(text, aggressive = true, allowOnline = allowOnline)

    /** Translates a title+overview pair, checking each field on its own. (The old version probed
     *  only the title and, if it looked English, returned both untouched - exactly wrong for
     *  anime, where the title is romaji/English but the synopsis is Japanese.) */
    suspend fun translatePair(title: String?, overview: String?, allowOnline: Boolean = true): Pair<String?, String?> =
        translateToEnglish(title, allowOnline) to translateDescription(overview, allowOnline)

    // ---------------------------------------------------------------------------------------
    // Translation
    // ---------------------------------------------------------------------------------------

    private suspend fun translate(text: String?, aggressive: Boolean, allowOnline: Boolean): String? {
        if (text.isNullOrBlank()) return text
        cache[text]?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                // Line by line, each in its own detected language - so English lines are left
                // alone and a bilingual description gets only its foreign part translated.
                var changed = false
                val out = ArrayList<String>()
                for (line in text.split("\n")) {
                    if (line.isBlank()) { out.add(line); continue }
                    val translated = translateLine(line, aggressive, allowOnline)
                    if (translated != null && translated != line) changed = true
                    out.add(translated ?: line)
                }
                val result = out.joinToString("\n")
                if (changed) cache[text] = result
                result
            } catch (t: Throwable) {
                t.rethrowIfFatal()
                text
            }
        }
    }

    /** Null means "leave this line as it is". */
    private suspend fun translateLine(line: String, aggressive: Boolean, allowOnline: Boolean): String? {
        val code = detectForeign(line, aggressive) ?: return null
        val onDevice = onDeviceLanguageFor(code, line)
        if (onDevice != null) onDeviceTranslate(line, onDevice)?.let { return it }
        return if (allowOnline) onlineTranslate(line, code) else null
    }

    /** The ML Kit translation language for [code], or null if there's no on-device model. */
    private fun onDeviceLanguageFor(code: String, text: String): String? {
        return try {
            TranslateLanguage.fromLanguageTag(code)?.let { return it }
            // Latin-script Bosnian / Serbian are close enough to Croatian (which has a model) to be
            // worth translating rather than leaving untouched.
            if (code == "bs" || code == "sr") {
                val c = scriptCounts(text)
                if (c.latin * 2 > c.total) return TranslateLanguage.fromLanguageTag("hr")
            }
            null
        } catch (t: Throwable) {
            t.rethrowIfFatal()
            null
        }
    }

    private suspend fun onDeviceTranslate(text: String, language: String): String? {
        val retryAfter = downloadRetryAfter[language]
        if (retryAfter != null && System.currentTimeMillis() < retryAfter) return null
        return try {
            val translator = getOrCreateTranslator(language)
            try {
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                downloadRetryAfter.remove(language)
            } catch (t: Throwable) {
                t.rethrowIfFatal()
                downloadRetryAfter[language] = System.currentTimeMillis() + DOWNLOAD_RETRY_COOLDOWN_MS
                return null
            }
            translateInChunks(translator, text)?.takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            t.rethrowIfFatal()
            null
        }
    }

    /** Translates one line sentence-pack by sentence-pack rather than handing a very long line
     *  to the model in one go. Returns null if any piece fails, so the caller keeps the
     *  complete original rather than a half-translated mix. */
    private suspend fun translateInChunks(translator: Translator, text: String): String? {
        val out = ArrayList<String>()
        for (piece in splitIntoChunks(text, maxChars = 1200)) {
            val t = translator.translate(piece).await()
            if (t.isBlank()) return null
            out.add(t)
        }
        return out.joinToString(" ")
    }

    private suspend fun getOrCreateTranslator(languageCode: String): Translator =
        translatorsLock.withLock {
            translators.getOrPut(languageCode) {
                val options = TranslatorOptions.Builder()
                    .setSourceLanguage(languageCode)
                    .setTargetLanguage(TranslateLanguage.ENGLISH)
                    .build()
                Translation.getClient(options)
            }
        }

    // ---------------------------------------------------------------------------------------
    // Online fallback
    // ---------------------------------------------------------------------------------------

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    }
    @Volatile private var onlineRetryAfter = 0L
    private const val ONLINE_ERROR_COOLDOWN_MS = 2 * 60 * 1000L
    private const val ONLINE_QUOTA_COOLDOWN_MS = 6 * 60 * 60 * 1000L

    /**
     * Last resort for languages ML Kit has no model for (Malayalam, Punjabi, Nepali, Sinhala,
     * Serbian, Armenian, Burmese, Odia, ...), via MyMemory's public translation API - no key
     * needed, though the anonymous tier is capped at ~5,000 characters a day and 500 bytes a
     * request. That's plenty for the rare show whose synopsis lands here, and it's only ever
     * used for show/movie-level text (never per-episode bulk) so it can't burn the allowance.
     *
     * It *does* send the text being translated to a third-party service - public synopsis/title
     * text only, nothing about you. If you'd rather not, [allowOnline] = false everywhere (or
     * deleting this function) turns it off; unsupported languages then just stay as-is.
     *
     * When the daily allowance runs out, MyMemory answers with a warning message *as if it were
     * the translation* - that's detected and discarded, never saved as a synopsis.
     */
    private suspend fun onlineTranslate(text: String, code: String): String? = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() < onlineRetryAfter) return@withContext null
        val source = when (code) { "auto" -> "Autodetect"; "zh" -> "zh-CN"; else -> code }
        val pieces = ArrayList<String>()
        try {
            for (chunk in splitByBytes(text, maxBytes = 450)) {
                val url = "https://api.mymemory.translated.net/get?q=${URLEncoder.encode(chunk, "UTF-8")}" +
                    "&langpair=${URLEncoder.encode("$source|en", "UTF-8")}"
                http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        onlineRetryAfter = System.currentTimeMillis() + ONLINE_ERROR_COOLDOWN_MS
                        return@withContext null
                    }
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val status = json.optInt("responseStatus", -1)
                    val translated = json.optJSONObject("responseData")?.optString("translatedText").orEmpty()
                    if (json.optBoolean("quotaFinished", false) || status == 429 ||
                        translated.startsWith("MYMEMORY WARNING", ignoreCase = true)
                    ) {
                        onlineRetryAfter = System.currentTimeMillis() + ONLINE_QUOTA_COOLDOWN_MS
                        return@withContext null
                    }
                    if (status != 200 || translated.isBlank()) return@withContext null
                    pieces.add(decodeEntities(translated))
                }
            }
            val joined = pieces.joinToString(" ")
            // Reject a "translation" that's unchanged or still mostly non-Latin - it didn't work.
            val c = scriptCounts(joined)
            if (joined.isBlank() || joined == text || (c.total > 0 && (c.total - c.latin) * 10 >= c.total * 3)) null else joined
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onlineRetryAfter = System.currentTimeMillis() + ONLINE_ERROR_COOLDOWN_MS
            null
        }
    }

    private fun decodeEntities(s: String): String =
        s.replace("&quot;", "\"").replace("&#34;", "\"").replace("&#39;", "'").replace("&apos;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    // ---------------------------------------------------------------------------------------
    // Chunking helpers
    // ---------------------------------------------------------------------------------------

    private fun sentencesOf(text: String): List<String> =
        text.split(Regex("(?<=[。！？!?.])\\s*")).filter { it.isNotEmpty() }

    private fun splitIntoChunks(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val chunks = ArrayList<String>()
        val cur = StringBuilder()
        for (s in sentencesOf(text)) {
            if (cur.isNotEmpty() && cur.length + s.length + 1 > maxChars) { chunks.add(cur.toString()); cur.setLength(0) }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(s)
        }
        if (cur.isNotEmpty()) chunks.add(cur.toString())
        return chunks
    }

    private fun byteLength(s: String) = s.toByteArray(Charsets.UTF_8).size

    /** Like [splitIntoChunks] but bounded by UTF-8 *bytes* - Malayalam, Cyrillic etc. take 2-3
     *  bytes per character, so a character limit would blow straight past a byte limit. */
    private fun splitByBytes(text: String, maxBytes: Int): List<String> {
        val chunks = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() { if (cur.isNotEmpty()) { chunks.add(cur.toString()); cur.setLength(0) } }
        for (s in sentencesOf(text)) {
            if (byteLength(s) > maxBytes) {
                flush()
                val piece = StringBuilder()
                var i = 0
                while (i < s.length) {
                    val n = Character.charCount(s.codePointAt(i))
                    val ch = s.substring(i, i + n)
                    if (piece.isNotEmpty() && byteLength(piece.toString()) + byteLength(ch) > maxBytes) {
                        chunks.add(piece.toString()); piece.setLength(0)
                    }
                    piece.append(ch)
                    i += n
                }
                if (piece.isNotEmpty()) chunks.add(piece.toString())
            } else {
                if (cur.isNotEmpty() && byteLength(cur.toString()) + 1 + byteLength(s) > maxBytes) flush()
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(s)
            }
        }
        flush()
        return chunks
    }

    /** Releases all cached on-device translator models. Not required for normal operation. */
    fun closeAll() {
        val snapshot = translators.values.toList()
        translators.clear()
        snapshot.forEach {
            try {
                it.close()
            } catch (_: Throwable) {
            }
        }
    }
}
