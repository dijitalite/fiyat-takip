package com.dijitalite.fiyattakip.motor

/**
 * Bağımlılıksız JSON okuma/yazma. Değerler: Map<String, Any?> (sıralı), List<Any?>, String,
 * Double/Long, Boolean, null. Okuma hoşgörülüdür (Python'daki json.loads(strict=False) ve
 * raw_decode gibi): metin içindeki satır sonu/sekme kabul edilir, ilk değerden sonraki fazlalık yok sayılır.
 */
object Json {
    class Hata(m: String) : Exception(m)

    fun oku(metin: String): Any? = Okuyucu(metin).also { it.bosluk() }.deger()

    /** İlk JSON değerini okur, gerisini bırakır; okunamazsa null. */
    fun okuGevsek(metin: String): Any? = try { oku(metin) } catch (e: Exception) { null }

    fun yaz(v: Any?, girinti: Boolean = false, sirali: Boolean = false): String {
        val sb = StringBuilder()
        yazDeger(sb, if (sirali) sirala(v) else v, if (girinti) 0 else -1)
        return sb.toString()
    }

    /** Python json.dump(sort_keys=True) gibi: nesne anahtarlarını sıralar (iç içe). */
    private fun sirala(v: Any?): Any? = when (v) {
        is Map<*, *> -> LinkedHashMap<String, Any?>().also { m -> v.keys.map { it.toString() }.sorted().forEach { k -> m[k] = sirala(v[k]) } }
        is List<*> -> v.map { sirala(it) }
        else -> v
    }

    private fun yazDeger(sb: StringBuilder, v: Any?, d: Int) {
        when (v) {
            null -> sb.append("null")
            is String -> yazMetin(sb, v)
            is Boolean -> sb.append(if (v) "true" else "false")
            is Int, is Long -> sb.append(v.toString())
            is Double -> if (v.isNaN() || v.isInfinite()) sb.append("null")
                         else if (v == Math.floor(v) && Math.abs(v) < 1e15) sb.append(v.toLong().toString()).append(".0")
                         else sb.append(v.toString())
            is Float -> yazDeger(sb, v.toDouble(), d)
            is Number -> sb.append(v.toString())
            is Map<*, *> -> {
                sb.append('{')
                var ilk = true
                for ((k, x) in v) {
                    if (!ilk) sb.append(',')
                    ilk = false
                    if (d >= 0) { sb.append('\n'); repeat(d + 1) { sb.append(' ') } }
                    yazMetin(sb, k.toString()); sb.append(if (d >= 0) ": " else ":")
                    yazDeger(sb, x, if (d >= 0) d + 1 else -1)
                }
                if (d >= 0 && v.isNotEmpty()) { sb.append('\n'); repeat(d) { sb.append(' ') } }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                var ilk = true
                for (x in v) {
                    if (!ilk) sb.append(',')
                    ilk = false
                    if (d >= 0) { sb.append('\n'); repeat(d + 1) { sb.append(' ') } }
                    yazDeger(sb, x, if (d >= 0) d + 1 else -1)
                }
                if (d >= 0 && v.isNotEmpty()) { sb.append('\n'); repeat(d) { sb.append(' ') } }
                sb.append(']')
            }
            is Set<*> -> yazDeger(sb, v.toList(), d)
            else -> yazMetin(sb, v.toString())
        }
    }

    private fun yazMetin(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ' || c == '\u2028' || c == '\u2029') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Okuyucu(val s: String) {
        var i = 0

        fun bosluk() { while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t' || s[i] == '\uFEFF')) i++ }

        fun deger(): Any? {
            bosluk()
            if (i >= s.length) throw Hata("beklenmeyen son")
            return when (val c = s[i]) {
                '{' -> nesne()
                '[' -> dizi()
                '"' -> metin()
                't' -> sabit("true", true)
                'f' -> sabit("false", false)
                'n' -> sabit("null", null)
                'N' -> sabit("NaN", Double.NaN)
                else -> if (c == '-' || c.isDigit()) sayi() else throw Hata("beklenmeyen '$c' ($i)")
            }
        }

        private fun sabit(k: String, v: Any?): Any? {
            if (!s.startsWith(k, i)) throw Hata("geçersiz değer ($i)")
            i += k.length
            return v
        }

        private fun nesne(): Map<String, Any?> {
            i++
            val m = LinkedHashMap<String, Any?>()
            bosluk()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                bosluk()
                if (i >= s.length || s[i] != '"') throw Hata("anahtar bekleniyor ($i)")
                val k = metin()
                bosluk()
                if (i >= s.length || s[i] != ':') throw Hata("':' bekleniyor ($i)")
                i++
                m[k] = deger()
                bosluk()
                if (i >= s.length) throw Hata("beklenmeyen son")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return m }
                throw Hata("',' ya da '}' bekleniyor ($i)")
            }
        }

        private fun dizi(): List<Any?> {
            i++
            val a = ArrayList<Any?>()
            bosluk()
            if (i < s.length && s[i] == ']') { i++; return a }
            while (true) {
                a.add(deger())
                bosluk()
                if (i >= s.length) throw Hata("beklenmeyen son")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return a }
                throw Hata("',' ya da ']' bekleniyor ($i)")
            }
        }

        private fun metin(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw Hata("kapanmamış metin")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) throw Hata("kapanmamış metin")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n')
                            'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw Hata("geçersiz \\u")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4
                            }
                            else -> throw Hata("geçersiz kaçış \\$e")
                        }
                    }
                    else -> sb.append(c)   // strict=False: denetim karakterleri kabul
                }
            }
        }

        private fun sayi(): Any {
            val bas = i
            if (s[i] == '-') i++
            if (s.startsWith("Infinity", i)) { i += 8; return if (s[bas] == '-') Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY }
            while (i < s.length && s[i].isDigit()) i++
            var kesir = false
            if (i < s.length && s[i] == '.') { kesir = true; i++; while (i < s.length && s[i].isDigit()) i++ }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                kesir = true; i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i].isDigit()) i++
            }
            val t = s.substring(bas, i)
            if (t == "-" || t.isEmpty()) throw Hata("geçersiz sayı ($bas)")
            return if (kesir) t.toDouble() else (t.toLongOrNull() ?: t.toDouble())
        }
    }
}

// ------------------------------------------------------------------ dinamik değer yardımcıları
// Python'daki dict/list mantığını Kotlin'de sade tutmak için.

typealias Obj = MutableMap<String, Any?>

fun obj(vararg p: Pair<String, Any?>): Obj = linkedMapOf(*p)

@Suppress("UNCHECKED_CAST")
fun Any?.asObj(): Obj? = this as? MutableMap<String, Any?> ?: (this as? Map<String, Any?>)?.let { LinkedHashMap(it) }

@Suppress("UNCHECKED_CAST")
fun Any?.asList(): List<Any?>? = this as? List<Any?>

/** Python'daki "truthy" denetimi. */
fun dogru(v: Any?): Boolean = when (v) {
    null -> false
    is Boolean -> v
    is String -> v.isNotEmpty()
    is Number -> v.toDouble() != 0.0
    is Collection<*> -> v.isNotEmpty()
    is Map<*, *> -> v.isNotEmpty()
    else -> true
}

fun Map<String, Any?>.s(k: String): String = when (val v = this[k]) { null -> ""; is String -> v; is Double -> if (v == Math.floor(v)) v.toLong().toString() else v.toString(); else -> v.toString() }
fun Map<String, Any?>.d(k: String): Double? = when (val v = this[k]) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull(); else -> null }
fun Map<String, Any?>.i(k: String): Int = (this[k] as? Number)?.toInt() ?: (this[k] as? String)?.toIntOrNull() ?: 0
fun Map<String, Any?>.b(k: String): Boolean = dogru(this[k])
fun Map<String, Any?>.o(k: String): Obj? = this[k].asObj()
fun Map<String, Any?>.l(k: String): List<Any?>? = this[k].asList()

/** setdefault(k, {}) — iç içe nesneyi (yoksa oluşturup) döndürür. */
@Suppress("UNCHECKED_CAST")
fun MutableMap<String, Any?>.alt(k: String): Obj {
    val v = this[k]
    if (v is MutableMap<*, *>) return v as Obj
    val yeni: Obj = if (v is Map<*, *>) LinkedHashMap(v as Map<String, Any?>) else LinkedHashMap()
    this[k] = yeni
    return yeni
}

@Suppress("UNCHECKED_CAST")
fun MutableMap<String, Any?>.altListe(k: String): MutableList<Any?> {
    val v = this[k]
    if (v is MutableList<*>) return v as MutableList<Any?>
    val yeni: MutableList<Any?> = if (v is List<*>) ArrayList(v) else ArrayList()
    this[k] = yeni
    return yeni
}

/** JSON'dan okunan değeri değiştirilebilir yapıya çevirir (iç içe). */
@Suppress("UNCHECKED_CAST")
fun degistirilebilir(v: Any?): Any? = when (v) {
    is Map<*, *> -> LinkedHashMap<String, Any?>().also { m -> v.forEach { (k, x) -> m[k.toString()] = degistirilebilir(x) } }
    is List<*> -> ArrayList<Any?>().also { a -> v.forEach { a.add(degistirilebilir(it)) } }
    else -> v
}
