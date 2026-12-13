package gw.pyramidpapercard.recognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.sqrt

/**
 * 点数模板库。模板是「原分辨率」墨量图（40x44，不缩放），从真机截图切。
 *
 * 关键教训：早先把 88x92 的数字区缩到 44x46 再匹配，丢了细节，A 和 4 老混。
 * 改成原分辨率 40x44 采样后，13 类全分得开（4局106样本留一交叉验证 100%）。
 * 模板不再分暗底/亮底——原分辨率下底色差异被"墨量=底色-灰度"归一化吸收。
 */
class RankTemplates(context: Context) {

    /** 模板像素尺寸，必须跟采样一致（原分辨率，不缩放） */
    val tw = 40
    val th = 44

    /** rank(1~13) -> 该点数所有模板的墨量数组 */
    private val banks = HashMap<Int, MutableList<FloatArray>>()
    private val rankNames = mapOf(
        1 to "A", 2 to "2", 3 to "3", 4 to "4", 5 to "5", 6 to "6", 7 to "7",
        8 to "8", 9 to "9", 10 to "10", 11 to "J", 12 to "Q", 13 to "K"
    )
    private val nameToRank = rankNames.entries.associate { it.value to it.key }

    init {
        val am = context.assets
        val files = try { am.list("templates") } catch (_: Exception) { null } ?: emptyArray()
        for (f in files) {
            if (!f.endsWith(".png")) continue
            val rank = nameToRank[f.removeSuffix(".png")] ?: continue
            val bmp = try {
                BitmapFactory.decodeStream(am.open("templates/$f"))
            } catch (_: Exception) { null } ?: continue
            banks.getOrPut(rank) { mutableListOf() }.add(loadTemplate(bmp))
            bmp.recycle()
        }
    }

    /** 加载模板图：读灰度当墨量，归一到总和=1 */
    private fun loadTemplate(bmp: Bitmap): FloatArray {
        val w = bmp.width
        val h = bmp.height
        val out = FloatArray(w * h)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        var sum = 0f
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val grayVal = 0.299f * r + 0.587f * g + 0.114f * b
            out[i] = maxOf(0f, grayVal)
            sum += out[i]
        }
        if (sum > 0f) for (i in out.indices) out[i] /= sum
        return out
    }

    /** 灰度 -> 墨量：底色(82分位)-灰度，截断≥0，归一化。用于实时截图采样。 */
    fun toInk(gray: FloatArray): FloatArray {
        val sorted = FloatArray(gray.size) { gray[it] }
        java.util.Arrays.sort(sorted)
        val bg = sorted[(sorted.size * 82) / 100]
        val out = FloatArray(gray.size) { i -> maxOf(0f, bg - gray[i]) }
        var sum = 0f
        for (v in out) sum += v
        if (sum > 0f) for (i in out.indices) out[i] /= sum
        return out
    }

    /** 归一化互相关，允许 ±3 像素平移 */
    private fun corr(a: FloatArray, b: FloatArray): Float {
        val w = tw
        val h = th
        val n = w * h
        var am = 0f
        for (v in a) am += v
        am /= n
        var best = -1f
        for (dy in -3..3) {
            for (dx in -3..3) {
                var bmean = 0f
                for (y in 0 until h) {
                    val sy = ((y + dy) % h + h) % h
                    for (x in 0 until w) {
                        val sx = ((x + dx) % w + w) % w
                        bmean += b[sy * w + sx]
                    }
                }
                bmean /= n
                var saa = 0f; var sbb = 0f; var sab = 0f
                for (y in 0 until h) {
                    val sy = ((y + dy) % h + h) % h
                    for (x in 0 until w) {
                        val sx = ((x + dx) % w + w) % w
                        val av = a[y * w + x] - am
                        val bv = b[sy * w + sx] - bmean
                        saa += av * av; sbb += bv * bv; sab += av * bv
                    }
                }
                val den = sqrt(saa * sbb)
                if (den < 1e-6f) continue
                val v = sab / den
                if (v > best) best = v
            }
        }
        return best
    }

    /** 识别点数，返回 1~13；模板空返回 -1 */
    fun recognize(input: FloatArray): Int {
        if (banks.isEmpty()) return -1
        var bestRank = -1
        var bestScore = -1f
        for ((rank, list) in banks) {
            var rs = -1f
            for (t in list) {
                val s = corr(input, t)
                if (s > rs) rs = s
            }
            if (rs > bestScore) { bestScore = rs; bestRank = rank }
        }
        return bestRank
    }

    fun symbol(rank: Int): String = rankNames[rank] ?: "?"
}
