package com.amcapcut.bridge

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max
import kotlin.math.roundToLong

data class ParsedLayer(
    val label: String,
    val keyframes: JSONArray
)

object XmlToCapcutConverter {

    private fun newUuid(): String = UUID.randomUUID().toString().uppercase()

    private fun parseBezier(easing: String): Triple<String, JSONObject, JSONObject> {
        val defaultLeft = JSONObject().put("x", 0.0).put("y", 0.0)
        val defaultRight = JSONObject().put("x", 1.0).put("y", 1.0)
        if (!easing.startsWith("cubicBezier")) {
            return Triple("Line", defaultLeft, defaultRight)
        }
        val parts = easing.trim().split("\\s+".toRegex())
        if (parts.size == 5) {
            val x1 = parts[1].toDoubleOrNull() ?: 0.0
            val y1 = parts[2].toDoubleOrNull() ?: 0.0
            val x2 = parts[3].toDoubleOrNull() ?: 1.0
            val y2 = parts[4].toDoubleOrNull() ?: 1.0
            return Triple(
                "Bezier",
                JSONObject().put("x", x1).put("y", y1),
                JSONObject().put("x", x2).put("y", y2)
            )
        }
        return Triple("Line", defaultLeft, defaultRight)
    }

    private data class KfPoint(
        val timeUs: Long,
        val value: Double,
        val curveType: String,
        val leftCtrl: JSONObject,
        val rightCtrl: JSONObject
    )

    private fun buildTrack(propType: String, points: List<KfPoint>): JSONObject {
        val sorted = points.sortedBy { it.timeUs }
        val kfList = JSONArray()
        for (pt in sorted) {
            kfList.put(
                JSONObject()
                    .put("id", newUuid())
                    .put("time_offset", max(0L, pt.timeUs))
                    .put("values", JSONArray().put(pt.value))
                    .put("curveType", pt.curveType)
                    .put("graphID", "")
                    .put("left_control", pt.leftCtrl)
                    .put("right_control", pt.rightCtrl)
            )
        }
        return JSONObject()
            .put("id", newUuid())
            .put("property_type", propType)
            .put("keyframe_list", kfList)
    }

    fun extractLayers(xmlText: String): List<ParsedLayer> {
        val factory = DocumentBuilderFactory.newInstance()
        val builder = factory.newDocumentBuilder()
        val doc = builder.parse(ByteArrayInputStream(xmlText.toByteArray(Charsets.UTF_8)))
        val root = doc.documentElement

        val width = root.getAttribute("width").toDoubleOrNull() ?: 1080.0
        val height = root.getAttribute("height").toDoubleOrNull() ?: 1920.0
        val halfW = width / 2.0
        val halfH = height / 2.0

        val results = mutableListOf<ParsedLayer>()
        val allNodes = root.getElementsByTagName("*")

        for (i in 0 until allNodes.length) {
            val elem = allNodes.item(i) as? Element ?: continue
            val tfList = elem.getElementsByTagName("transform")
            if (tfList.length == 0) continue

            val tf = tfList.item(0) as Element
            if (tf.parentNode != elem) continue

            val label = elem.getAttribute("label").ifBlank {
                elem.getAttribute("name").ifBlank { "Layer_${results.size + 1}" }
            }

            val tracks = linkedMapOf(
                "KFTypePositionX" to mutableListOf<KfPoint>(),
                "KFTypePositionY" to mutableListOf<KfPoint>(),
                "KFTypeScaleX" to mutableListOf<KfPoint>(),
                "KFTypeScaleY" to mutableListOf<KfPoint>(),
                "KFTypeRotation" to mutableListOf<KfPoint>(),
                "KFTypeAlpha" to mutableListOf<KfPoint>()
            )

            parseProp(tf, "location") { tUs, rawVal, curve, lCtrl, rCtrl ->
                val coords = rawVal.split(",").mapNotNull { it.trim().toDoubleOrNull() }
                if (coords.size >= 2) {
                    val normX = (coords[0] - halfW) / halfW
                    val normY = -((coords[1] - halfH) / halfH)
                    tracks["KFTypePositionX"]?.add(KfPoint(tUs, normX, curve, lCtrl, rCtrl))
                    tracks["KFTypePositionY"]?.add(KfPoint(tUs, normY, curve, lCtrl, rCtrl))
                }
            }

            parseProp(tf, "scale") { tUs, rawVal, curve, lCtrl, rCtrl ->
                val vals = rawVal.split(",").mapNotNull { it.trim().toDoubleOrNull() }
                if (vals.isNotEmpty()) {
                    val sx = vals[0]
                    val sy = if (vals.size > 1) vals[1] else sx
                    tracks["KFTypeScaleX"]?.add(KfPoint(tUs, sx, curve, lCtrl, rCtrl))
                    tracks["KFTypeScaleY"]?.add(KfPoint(tUs, sy, curve, lCtrl, rCtrl))
                }
            }

            parseProp(tf, "rotation") { tUs, rawVal, curve, lCtrl, rCtrl ->
                rawVal.trim().toDoubleOrNull()?.let { angle ->
                    tracks["KFTypeRotation"]?.add(KfPoint(tUs, angle, curve, lCtrl, rCtrl))
                }
            }

            parseProp(tf, "opacity") { tUs, rawVal, curve, lCtrl, rCtrl ->
                rawVal.trim().toDoubleOrNull()?.let { alpha ->
                    tracks["KFTypeAlpha"]?.add(KfPoint(tUs, alpha, curve, lCtrl, rCtrl))
                }
            }

            val commonKf = JSONArray()
            for ((prop, pts) in tracks) {
                if (pts.isNotEmpty()) {
                    commonKf.put(buildTrack(prop, pts))
                }
            }
            if (commonKf.length() > 0) {
                results.add(ParsedLayer(label, commonKf))
            }
        }
        return results
    }

    private fun parseProp(
        tf: Element,
        tagName: String,
        onKf: (Long, String, String, JSONObject, JSONObject) -> Unit
    ) {
        val list = tf.getElementsByTagName(tagName)
        if (list.length == 0) return
        val propElem = list.item(0) as Element
        val kfs = propElem.getElementsByTagName("kf")
        for (i in 0 until kfs.length) {
            val kf = kfs.item(i) as Element
            val tSec = kf.getAttribute("t").toDoubleOrNull() ?: continue
            val vStr = kf.getAttribute("v")
            val eStr = kf.getAttribute("e")
            val (curve, lCtrl, rCtrl) = parseBezier(eStr)
            onKf((tSec * 1_000_000.0).roundToLong(), vStr, curve, lCtrl, rCtrl)
        }
    }

    fun applyToDraft(draftJsonStr: String, keyframes: JSONArray, clipIndex: Int): String {
        val root = JSONObject(draftJsonStr)
        val tracks = root.optJSONArray("tracks")
            ?: throw IllegalStateException("Track tidak ditemukan di draft.")

        for (i in 0 until tracks.length()) {
            val track = tracks.getJSONObject(i)
            if (track.optString("type") == "video") {
                val segments = track.optJSONArray("segments")
                    ?: throw IllegalStateException("Belum ada klip video di timeline utama.")
                if (clipIndex !in 0 until segments.length()) {
                    throw IndexOutOfBoundsException("Urutan klip ke-$clipIndex tidak ada.")
                }
                segments.getJSONObject(clipIndex).put("common_keyframes", keyframes)
                return root.toString(2)
            }
        }
        throw IllegalStateException("Video track utama tidak ditemukan.")
    }
}
