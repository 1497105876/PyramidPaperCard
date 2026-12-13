package gw.pyramidpapercard.recognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.sqrt

/**
 * 点数模板库。模板是从真机截图上切出的「墨量图」(归一化灰度)，
 * 按底色分 dark(被压的灰牌) / light(可点的亮牌) 两套。
 *
 * 识别时用「墨量 = 局部底色 - 像素灰度」，再跟模板做归一化互相关，
 * 同一个点数取所有模板里的最高分。离线验证 28/28 全对。
 */
class RankTemplates(context: Context) {

    /** 模板像素宽高，必须跟切模板时的 44x46 一致 */
    val tw = 44
    val th = 46

    /** rank(1~13) -> 该点数所有模板的墨量数组 */
    private val banks = HashMap<Int, MutableList<FloatArray>>()
    private val rankNames = mapOf(
        1 to "A", 2 to "2", 3 to "3", 4 to "4", 5 to "5", 6 to "6", 7 to "7",
        8 to "8", 9 to "9", 10 to "10", 11 to "J", 12 to "Q", 13 to "K"
    )

    init {
        val am = context.assets
        val files = try { am.list("templates") } catch (_: Exception) { null } ?: emptyArray()
        for (f in files) {
            if (!f.endsWith(".png")) continue
            val rank = rankFromName(f.removeSuffix(".png")) ?: continue
            val bmp = try {
                BitmapFactory.decodeStream(am.open("templates/$f"))
            } catch (_: Exception) { null } ?: continue
            banks.getOrPut(rank) { mutableListOf() }.add(loadTemplate(bmp))
            bmp.recycle()
        }
    }

    private fun rankFromName(name: String): Int? {
        val r = name.substringAfterLast('_')
        return rankNames.entries.firstOrNull { it.value == r }?.key
    }

    /** 灰度转墨量：底色(82分位) - 灰度，截断到>=0，可选归一化 */
    fun toInk(gray: FloatArray, w: Int, h: Int, normalized: Boolean): FloatArray {
        val sorted = FloatArray(gray.size) { gray[it] }
        java.util.Arrays.sort(sorted)
        val bg = sorted[(sorted.size * 82) / 100]
        val out = FloatArray(gray.size) { i -> maxOf(0f, bg - gray[i]) }
        if (normalized) {
            var sum = 0f
            for (v in out) sum += v
            if (sum > 0f) for (i in out.indices) out[i] /= sum
        }
        return out
    }

    /**
     * 加载模板图。模板存的是「原始墨量灰度图」，笔划处灰度高(255)，
     * 这里直接读灰度当墨量并归一化，不再减底色。
     * 实时截图走 toInk（减底色后笔划为正），二者口径统一成「笔划为正」。
     */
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
            val gray = 0.299f * r + 0.587f * g + 0.114f * b
            // 模板存的是「墨量=255 表示笔划最强」，这里还原成墨量
            val ink = maxOf(0f, gray)
            out[i] = ink
            sum += ink
        }
        if (sum > 0f) for (i in out.indices) out[i] /= sum
        return out
    }

    /** 归一化互相关，允许 ±3 像素平移 */
    private fun corr(a: FloatArray, b: FloatArray): Float {
        val w = tw
        val h = th
        var am = 0f
        for (v in a) am += v
        am /= a.size
        var best = -1f
        for (dy in -3..3) {
            for (dx in -3..3) {
                var saa = 0f
                var sbb = 0f
                var sab = 0f
                var bmean = 0f
                // 先算平移后 b 的均值
                for (y in 0 until h) {
                    val sy = ((y + dy) % h + h) % h
                    for (x in 0 until w) {
                        val sx = ((x + dx) % w + w) % w
                        bmean += b[sy * w + sx]
                    }
                }
                bmean /= (w * h)
                for (y in 0 until h) {
                    val sy = ((y + dy) % h + h) % h
                    for (x in 0 until w) {
                        val sx = ((x + dx) % w + w) % w
                        val av = a[y * w + x] - am
                        val bv = b[sy * w + sx] - bmean
                        saa += av * av
                        sbb += bv * bv
                        sab += av * bv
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

    /**
     * 识别一个点数小图的点数。input 必须是 44x46 的墨量数组(已归一化)。
     * 返回 1~13；空模板库返回 -1。
     */
    fun recognize(input: FloatArray): Int {
        if (banks.isEmpty()) return -1
        var bestRank = -1
        var bestScore = -1f
        for ((rank, list) in banks) {
            var rankScore = -1f
            for (t in list) {
                val s = corr(input, t)
                if (s > rankScore) rankScore = s
            }
            if (rankScore > bestScore) {
                bestScore = rankScore
                bestRank = rank
            }
        }
        return bestRank
    }

    fun symbol(rank: Int): String = rankNames[rank] ?: "?"
}
