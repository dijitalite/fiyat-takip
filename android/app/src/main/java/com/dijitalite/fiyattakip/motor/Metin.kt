package com.dijitalite.fiyattakip.motor

import java.net.URLDecoder
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.regex.Matcher
import java.util.regex.Pattern

/** Python'daki re, html, urllib ve datetime davranışlarının birebir karşılıkları. */
object Metin {

    // ------------------------------------------------------------------ düzenli ifadeler
    // Python 3'te \s, \d, \w Unicode'a göre çalışır. Android'in düzenli ifade motoru (ICU) bunu zaten
    // böyle yapar ve UNICODE_CHARACTER_CLASS bayrağını KABUL ETMEZ (hata fırlatır); bilgisayardaki Java'da
    // (sınamalarda) aynı davranış için bayrak gerekir.
    val ANDROID: Boolean = (System.getProperty("java.vm.name") ?: "").contains("Dalvik", ignoreCase = true) ||
        (System.getProperty("java.vendor") ?: "").contains("Android", ignoreCase = true)
    val U: Int = if (ANDROID) 0 else Pattern.UNICODE_CHARACTER_CLASS
    val I: Int = if (ANDROID) Pattern.CASE_INSENSITIVE else (Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
    const val S = Pattern.DOTALL

    fun rx(p: String, bayrak: Int = 0): Pattern = Pattern.compile(p, U or bayrak)

    fun Pattern.ara(t: CharSequence, bas: Int = 0, son: Int = t.length): Matcher? {
        val m = matcher(t)
        m.region(bas.coerceIn(0, t.length), son.coerceIn(0, t.length))
        return if (m.find()) m else null
    }

    fun Pattern.bulur(t: CharSequence): Boolean = matcher(t).find()

    fun Pattern.hepsi(t: CharSequence, grup: Int = 1): List<String> {
        val m = matcher(t)
        val out = ArrayList<String>()
        while (m.find()) out.add(m.group(grup) ?: "")
        return out
    }

    /** re.match: yalnızca baştan eşleşme. */
    fun Pattern.bastan(t: CharSequence): Matcher? {
        val m = matcher(t)
        return if (m.lookingAt()) m else null
    }

    fun Pattern.degistir(t: CharSequence, ile: String): String = matcher(t).replaceAll(Matcher.quoteReplacement(ile))

    /** re.escape */
    fun kacis(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            if (c.isLetterOrDigit() || c == '_') sb.append(c) else sb.append('\\').append(c)
        }
        return sb.toString()
    }

    // Python str.lower()/upper(): Türkçe kurallarına göre DEĞİL, Unicode varsayılanına göre
    fun kucuk(s: String) = s.lowercase(Locale.ROOT)
    fun buyuk(s: String) = s.uppercase(Locale.ROOT)

    // ------------------------------------------------------------------ HTML

    private val VARLIK = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0",
        "ccedil" to "ç", "Ccedil" to "Ç", "ouml" to "ö", "Ouml" to "Ö", "uuml" to "ü", "Uuml" to "Ü",
        "scedil" to "ş", "Scedil" to "Ş", "gbreve" to "ğ", "Gbreve" to "Ğ", "Idot" to "İ", "imath" to "ı",
        "inodot" to "ı", "acirc" to "â", "Acirc" to "Â", "icirc" to "î", "Icirc" to "Î", "ucirc" to "û",
        "Ucirc" to "Û", "eacute" to "é", "Eacute" to "É", "aacute" to "á", "agrave" to "à", "egrave" to "è",
        "auml" to "ä", "Auml" to "Ä", "szlig" to "ß", "copy" to "©", "reg" to "®", "trade" to "™",
        "hellip" to "…", "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“",
        "rdquo" to "”", "laquo" to "«", "raquo" to "»", "middot" to "·", "bull" to "•", "times" to "×",
        "euro" to "€", "pound" to "£", "deg" to "°", "plusmn" to "±", "frac12" to "½", "shy" to "\u00AD",
        "sol" to "/", "colon" to ":", "comma" to ",", "period" to ".", "num" to "#", "excl" to "!",
        "quest" to "?", "lpar" to "(", "rpar" to ")", "equals" to "=", "plus" to "+", "dollar" to "$",
        "percnt" to "%", "ast" to "*", "lowbar" to "_", "hyphen" to "-", "semi" to ";", "commat" to "@",
        "lsqb" to "[", "rsqb" to "]", "lcub" to "{", "rcub" to "}", "verbar" to "|", "Tab" to "\t",
        "NewLine" to "\n", "zwj" to "\u200D", "zwnj" to "\u200C", "lrm" to "\u200E", "rlm" to "\u200F",
        "thinsp" to "\u2009", "ensp" to "\u2002", "emsp" to "\u2003", "TRY" to "₺",
    )
    private val VARLIK_RX = Pattern.compile("&(#[0-9]+;?|#[xX][0-9a-fA-F]+;?|[A-Za-z][A-Za-z0-9]*;)")

    /** html.unescape (yaygın varlıklar + sayısal karakter başvuruları). */
    fun unescape(s: String): String {
        if (s.indexOf('&') < 0) return s
        val m = VARLIK_RX.matcher(s)
        val sb = StringBuffer()
        while (m.find()) {
            val g = m.group(1)
            val r: String? = if (g.startsWith("#")) {
                val t = g.trimEnd(';')
                val n = try { if (t[1] == 'x' || t[1] == 'X') t.substring(2).toInt(16) else t.substring(1).toInt() } catch (e: Exception) { -1 }
                when {
                    n == 0 || n in 0xD800..0xDFFF || n > 0x10FFFF -> "\uFFFD"
                    n < 0 -> null
                    n in 0x80..0x9F -> String(Character.toChars(CP1252.getOrElse(n - 0x80) { n }))
                    else -> String(Character.toChars(n))
                }
            } else VARLIK[g.dropLast(1)]
            m.appendReplacement(sb, Matcher.quoteReplacement(r ?: m.group(0)))
        }
        m.appendTail(sb)
        return sb.toString()
    }

    private val CP1252 = intArrayOf(0x20AC, 0x81, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030,
        0x0160, 0x2039, 0x0152, 0x8D, 0x017D, 0x8F, 0x90, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014,
        0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x9D, 0x017E, 0x0178)

    /** html.escape (quote=True) */
    fun escape(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#x27;")

    // ------------------------------------------------------------------ adresler (urllib.parse)

    class Parca(val scheme: String, val netloc: String, val path: String, val query: String, val fragment: String)

    /** urlsplit */
    fun urlsplit(u: String): Parca {
        var url = u
        var scheme = ""
        val sm = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*):").find(url)
        if (sm != null) { scheme = sm.groupValues[1].lowercase(Locale.ROOT); url = url.substring(sm.value.length) }
        var netloc = ""
        if (url.startsWith("//")) {
            val rest = url.substring(2)
            val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
            netloc = rest.substring(0, end)
            url = rest.substring(end)
        }
        var fragment = ""
        val h = url.indexOf('#')
        if (h >= 0) { fragment = url.substring(h + 1); url = url.substring(0, h) }
        var query = ""
        val q = url.indexOf('?')
        if (q >= 0) { query = url.substring(q + 1); url = url.substring(0, q) }
        return Parca(scheme, netloc, url, query, fragment)
    }

    fun urlunsplit(p: Parca): String {
        val sb = StringBuilder()
        if (p.scheme.isNotEmpty()) sb.append(p.scheme).append(':')
        if (p.netloc.isNotEmpty() || p.scheme in setOf("http", "https", "ftp", "file")) sb.append("//").append(p.netloc)
        sb.append(if (p.netloc.isNotEmpty() && p.path.isNotEmpty() && !p.path.startsWith("/")) "/" + p.path else p.path)
        if (p.query.isNotEmpty()) sb.append('?').append(p.query)
        if (p.fragment.isNotEmpty()) sb.append('#').append(p.fragment)
        return sb.toString()
    }

    /** unquote (yüzde kodlarını UTF-8 olarak çözer, + işaretine dokunmaz) */
    fun unquote(s: String): String {
        if (s.indexOf('%') < 0) return s
        val out = java.io.ByteArrayOutputStream()
        val sb = StringBuilder()
        var i = 0
        fun bosalt() { if (out.size() > 0) { sb.append(String(out.toByteArray(), Charsets.UTF_8)); out.reset() } }
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hx = s.substring(i + 1, minOf(i + 3, s.length))
                val n = if (hx.length == 2 && hx.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) hx.toInt(16) else -1
                if (n >= 0) { out.write(n); i += 3; continue }
            }
            bosalt()
            sb.append(c)
            i++
        }
        bosalt()
        return sb.toString()
    }

    fun unquotePlus(s: String) = unquote(s.replace('+', ' '))

    /** quote_plus (safe=""): harf, rakam ve _.-~ dışındakiler %XX olur, boşluk + olur. */
    fun quotePlus(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = (b.toInt() and 0xFF)
            when {
                c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '_'.code || c == '.'.code || c == '-'.code || c == '~'.code -> sb.append(c.toChar())
                c == ' '.code -> sb.append('+')
                else -> sb.append('%').append(String.format("%02X", c))
            }
        }
        return sb.toString()
    }

    /** quote (safe="/"): adres parçası için */
    fun quote(s: String, guvenli: String = "/"): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = (b.toInt() and 0xFF)
            val ch = c.toChar()
            when {
                c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || ch in "_.-~" || (c < 128 && ch in guvenli) -> sb.append(ch)
                else -> sb.append('%').append(String.format("%02X", c))
            }
        }
        return sb.toString()
    }

    /** parse_qsl(keep_blank_values=True) */
    fun parseQsl(q: String, bosKalsin: Boolean = true): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (parca in q.split('&')) {
            if (parca.isEmpty()) continue
            val esit = parca.indexOf('=')
            val (k, v) = if (esit >= 0) parca.substring(0, esit) to parca.substring(esit + 1) else {
                if (!bosKalsin) continue
                parca to ""
            }
            if (v.isEmpty() && !bosKalsin) continue
            out.add(unquotePlus(k) to unquotePlus(v))
        }
        return out
    }

    /** parse_qs: anahtar -> değerler (boş değerler atılır) */
    fun parseQs(q: String): Map<String, List<String>> {
        val m = LinkedHashMap<String, MutableList<String>>()
        for ((k, v) in parseQsl(q, bosKalsin = false)) m.getOrPut(k) { ArrayList() }.add(v)
        return m
    }

    fun urlencode(q: List<Pair<String, String>>): String = q.joinToString("&") { quotePlus(it.first) + "=" + quotePlus(it.second) }

    /** urljoin (yaygın durumlar) */
    fun urljoin(base: String, ref: String): String {
        if (ref.isEmpty()) return base
        if (Regex("^[A-Za-z][A-Za-z0-9+.\\-]*:").containsMatchIn(ref)) return ref
        return try { java.net.URI(base).resolve(ref.replace(" ", "%20")).toString() } catch (e: Exception) { ref }
    }

    fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
        .joinToString("") { String.format("%02x", it) }

    @Suppress("unused")
    fun decodeForm(s: String): String = URLDecoder.decode(s, "UTF-8")

    // ------------------------------------------------------------------ zaman (Türkiye, +03:00)

    val TR: ZoneOffset = ZoneOffset.ofHours(3)
    private val DAKIKA = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mmxxx")
    private val SANIYE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

    /** Testlerde zamanı sabitlemek için */
    var saat: () -> OffsetDateTime = { OffsetDateTime.now(TR) }

    fun simdi(): OffsetDateTime = saat().withOffsetSameInstant(TR)

    /** isoformat(timespec="minutes") */
    fun dakika(t: OffsetDateTime = simdi()): String = t.format(DAKIKA)
    fun saniye(t: OffsetDateTime = simdi()): String = t.format(SANIYE)

    /** datetime.fromisoformat; saat dilimi yoksa Türkiye saati sayılır. Okunamazsa null. */
    fun zaman(s: String?): OffsetDateTime? {
        if (s.isNullOrBlank()) return null
        val t = s.trim()
        return try { OffsetDateTime.parse(t) } catch (e: Exception) {
            try { LocalDateTime.parse(t).atOffset(TR) } catch (e2: Exception) {
                try { java.time.LocalDate.parse(t).atStartOfDay().atOffset(TR) } catch (e3: Exception) { null }
            }
        }
    }

    /** Verilen zamandan bu yana geçen saat; zaman yoksa/okunamazsa çok büyük (1e9). */
    fun saatOnce(s: String?): Double {
        val t = zaman(s) ?: return 1e9
        return java.time.Duration.between(t.toInstant(), simdi().toInstant()).toMillis() / 3_600_000.0
    }

    /** Python: f"{x:,.2f}" Türkçe biçimde "8.544,90 TL" */
    fun tl(x: Double?): String {
        if (x == null) return "-"
        val s = String.format(Locale.US, "%,.2f", x).replace(",", "X").replace(".", ",").replace("X", ".")
        return "$s TL"
    }
}
