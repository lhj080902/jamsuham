package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kr.jamsuham.core.world.NearShapes
import java.util.Base64

/** 웹 화면(`walk.js` 의 `region`)과 접속용 서버 사이에서 쓰는 모양 */
fun NearShapes.json(): JsonObject = JsonObject().apply {
    addProperty("k", key)
    addProperty("x0", x0)
    addProperty("y0", y0)
    addProperty("z0", z0)
    addProperty("sx", NearShapes.SX)
    addProperty("sy", NearShapes.SY)
    addProperty("sz", NearShapes.SZ)
    addProperty("minY", minY)
    add("shapes", JsonArray().also { a -> for (s in shapes) a.add(JsonArray().also { b -> for (v in s) b.add(v) }) })
    addProperty("cells", Base64.getEncoder().encodeToString(cells))
}
