import com.example.photosearch.data.BoundingBox
import com.example.photosearch.data.DetectedObject
import com.example.photosearch.data.PhotoLabel
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.search.GroundingBox
import com.example.photosearch.search.GroundingMatcher
import com.example.photosearch.search.GroundingParser

/**
 * v3.17.0 离线评测：搜索结果目标定位框解析、本地对象框匹配与 Fit/Crop 坐标映射。
 */
private var passed = 0
private var total = 0

private fun check(name: String, cond: Boolean, detail: String = "") {
    total++
    if (cond) {
        passed++
        println("  PASS  $name" + if (detail.isEmpty()) "" else "  ($detail)")
    } else {
        println("  FAIL  $name" + if (detail.isEmpty()) "" else "  ($detail)")
    }
}

private fun near(a: Float, b: Float, eps: Float = 0.001f) = kotlin.math.abs(a - b) <= eps

private fun meta(
    w: Int = 1000,
    h: Int = 800,
    objects: List<DetectedObject> = emptyList(),
    labels: List<PhotoLabel> = emptyList()
) = PhotoMetadata(
    photoId = 1, labels = labels, detectedObjects = objects,
    width = w, height = h, isAnalyzed = true
)

fun main() {
    println("=== GroundingEval (v3.17.0 目标定位框) ===")

    // 1. 月亮：0..1000 归一化
    val moon = GroundingParser.parse(
        """{"boxes":[{"label":"月亮","box":[620,120,760,260],"confidence":0.93}]}"""
    )
    check("解析 0..1000 坐标", moon.size == 1 &&
        near(moon[0].left, 0.62f) && near(moon[0].top, 0.12f) &&
        near(moon[0].right, 0.76f) && near(moon[0].bottom, 0.26f) &&
        moon[0].label == "月亮" && near(moon[0].confidence, 0.93f))

    // 2. 0..1 坐标 + 代码块 + <think> + 尾逗号
    val mixed = GroundingParser.parse(
        """<think>先找出目标位置</think>```json
        {"boxes":[{"label":"猫","bbox":[0.1,0.2,0.4,0.5,],}],}
        ```"""
    )
    check("容错 think/代码块/尾逗号 + 0..1 坐标", mixed.size == 1 &&
        near(mixed[0].left, 0.1f) && near(mixed[0].right, 0.4f) && mixed[0].label == "猫")

    // 3. xywh 对象形式
    val xywh = GroundingParser.parse(
        """{"boxes":[{"label":"杯子","box":{"x":200,"y":300,"width":100,"height":150}}]}"""
    )
    check("解析 xywh 对象形式", xywh.size == 1 &&
        near(xywh[0].left, 0.2f) && near(xywh[0].top, 0.3f) &&
        near(xywh[0].right, 0.3f) && near(xywh[0].bottom, 0.45f))

    // 4. 无效框过滤
    check("拒绝整图框", GroundingParser.parse(
        """{"boxes":[{"label":"背景","box":[0,0,1000,1000]}]}"""
    ).isEmpty())
    check("拒绝过小框", GroundingParser.parse(
        """{"boxes":[{"label":"点","box":[10,10,12,12]}]}"""
    ).isEmpty())
    val reversed = GroundingParser.parse("""{"boxes":[{"label":"反","box":[600,200,400,100]}]}""")
    check("反转坐标自动规范角点顺序", reversed.size == 1 && near(reversed[0].left, 0.4f) &&
        near(reversed[0].top, 0.1f) && near(reversed[0].right, 0.6f) && near(reversed[0].bottom, 0.2f))

    // 5. 超过 5 个框截断
    val many = (0 until 8).map { """{"label":"o$it","box":[${it * 100},100,${it * 100 + 60},200]}""" }
    val manyRes = GroundingParser.parse("""{"boxes":[${many.joinToString(",")}]}""")
    check("最多返回 5 个框", manyRes.size == 5)

    // 6. 空结果与非 JSON
    check("空 boxes 正常返回", GroundingParser.parse("""{"boxes":[]}""").isEmpty())
    check("自由文本不误判", GroundingParser.parse("没找到月亮").isEmpty())

    // 7. 本地对象框匹配：猫 / 单字 / 英文
    val catObj = DetectedObject("cat", 0.88f, BoundingBox(100, 80, 200, 240))
    val carObj = DetectedObject("car", 0.91f, BoundingBox(300, 400, 300, 200))
    val m = meta(1000, 800, listOf(catObj, carObj))
    val catBoxes = GroundingMatcher.localBoxes(m, "猫")
    check("本地框中文匹配 + 归一化", catBoxes.size == 1 &&
        near(catBoxes[0].left, 0.1f) && near(catBoxes[0].top, 0.1f) &&
        near(catBoxes[0].right, 0.3f) && near(catBoxes[0].bottom, 0.4f) &&
        catBoxes[0].source == GroundingBox.Source.LOCAL)
    check("本地框单字匹配", GroundingMatcher.localBoxes(m, "猫").size == 1)
    check("本地框英文匹配", GroundingMatcher.localBoxes(m, "car").size == 1)
    check("本地框搜索月亮不误框", GroundingMatcher.localBoxes(m, "月亮").isEmpty())
    check("本地框搜索牙不误框车", GroundingMatcher.localBoxes(m, "牙").isEmpty())
    check("无尺寸元数据不画框", GroundingMatcher.localBoxes(meta(0, 0, listOf(catObj)), "猫").isEmpty())

    // 8. Fit 映射：宽图 1000x500 放入 400x400 容器，上下各留 100
    val fit = GroundingMatcher.fitRect(
        GroundingBox("x", 0.5f, 0.5f, 0.6f, 0.6f), 1000, 500, 400, 400
    )!!
    check("Fit 居中偏移与缩放", near(fit[0], 200f) && near(fit[1], 200f) &&
        near(fit[2], 40f) && near(fit[3], 20f), fit.joinToString(","))

    // 9. Crop 映射：1000x500 居中裁到 400x400 方形缩略图
    val crop = GroundingMatcher.cropRect(
        GroundingBox("x", 0.5f, 0.5f, 0.6f, 0.6f), 1000, 500, 400, 400
    )!!
    check("Crop 居中裁切映射", near(crop[0], 200f) && near(crop[1], 200f) &&
        near(crop[2], 80f) && near(crop[3], 40f), crop.joinToString(","))

    // 10. VLM 与本地框去重合并
    val vlm = GroundingParser.parse("""{"boxes":[{"label":"猫","box":[100,80,300,320]}]}""")
    val merged = GroundingMatcher.merge(vlm, catBoxes)
    check("VLM 与本地重叠框去重", merged.size == 1 && merged[0].source == GroundingBox.Source.VLM)
    val merged2 = GroundingMatcher.merge(vlm, listOf(
        GroundingBox("月亮", 0.7f, 0.1f, 0.8f, 0.2f, source = GroundingBox.Source.LOCAL)
    ))
    check("不重叠框保留", merged2.size == 2)

    println("=== $passed / $total PASSED ===")
    if (passed != total) kotlin.system.exitProcess(1)
}
