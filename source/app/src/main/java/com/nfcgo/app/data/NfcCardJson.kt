package com.nfcgo.app.data

import org.json.JSONArray
import org.json.JSONObject

fun NfcCard.toJson(): JSONObject {
    val o = JSONObject()
    o.put("id", id)
    o.put("name", name)
    o.put("createdAt", createdAt)
    o.put("uid", uidHex)
    o.put("tagType", tagType)
    o.put("sizeBytes", sizeBytes)
    o.put("techList", JSONArray(techList))
    atqaHex?.let { o.put("atqa", it) }
    sakHex?.let { o.put("sak", it) }
    historicalBytesHex?.let { o.put("historical", it) }

    o.put("ndef", JSONArray().apply {
        ndefRecords.forEach { r ->
            put(JSONObject().apply {
                put("tnf", r.tnf)
                put("type", r.typeHex)
                put("payload", r.payloadHex)
                r.text?.let { put("text", it) }
                r.uri?.let { put("uri", it) }
            })
        }
    })

    mifareClassic?.let { mc ->
        o.put("mifareClassic", JSONObject().apply {
            put("type", mc.type)
            put("sectorCount", mc.sectorCount)
            put("sectors", JSONArray().apply {
                mc.sectors.forEach { s ->
                    put(JSONObject().apply {
                        put("index", s.index)
                        put("blocks", JSONArray().apply {
                            s.blocks.forEach { b ->
                                put(JSONObject().apply {
                                    put("index", b.index)
                                    put("hex", b.hex)
                                    put("readable", b.readable)
                                })
                            }
                        })
                        s.keyAHex?.let { put("keyA", it) }
                        s.keyBHex?.let { put("keyB", it) }
                        s.accessBitsHex?.let { put("access", it) }
                        s.authKeyType?.let { put("keyType", it) }
                    })
                }
            })
        })
    }

    ultralight?.let { ul ->
        o.put("ultralight", JSONObject().apply {
            put("type", ul.type)
            put("pages", JSONArray().apply {
                ul.pages.forEach { p ->
                    put(JSONObject().apply {
                        put("index", p.index)
                        put("hex", p.hex)
                        put("readable", p.readable)
                    })
                }
            })
        })
    }
    return o
}

fun cardFromJson(o: JSONObject): NfcCard {
    fun String?.orNull(): String? = this?.takeIf { it.isNotBlank() }

    val techs = mutableListOf<String>()
    o.optJSONArray("techList")?.let { arr ->
        for (i in 0 until arr.length()) techs.add(arr.getString(i))
    }

    val ndef = mutableListOf<NdefRecordData>()
    o.optJSONArray("ndef")?.let { arr ->
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            ndef.add(
                NdefRecordData(
                    tnf = r.optInt("tnf", 0),
                    typeHex = r.optString("type", ""),
                    payloadHex = r.optString("payload", ""),
                    text = r.optString("text").orNull(),
                    uri = r.optString("uri").orNull(),
                )
            )
        }
    }

    val mc = o.optJSONObject("mifareClassic")?.let { m ->
        MifareClassicDump(
            type = m.optString("type", "MIFARE Classic"),
            sectorCount = m.optInt("sectorCount", 0),
            sectors = buildList {
                val arr = m.optJSONArray("sectors") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val s = arr.getJSONObject(i)
                    add(
                        SectorDump(
                            index = s.optInt("index", i),
                            blocks = buildList {
                                val bArr = s.optJSONArray("blocks") ?: JSONArray()
                                for (j in 0 until bArr.length()) {
                                    val b = bArr.getJSONObject(j)
                                    add(
                                        BlockData(
                                            index = b.optInt("index", j),
                                            hex = b.optString("hex", ""),
                                            readable = b.optBoolean("readable", false),
                                        )
                                    )
                                }
                            },
                            keyAHex = s.optString("keyA").orNull(),
                            keyBHex = s.optString("keyB").orNull(),
                            accessBitsHex = s.optString("access").orNull(),
                            authKeyType = s.optString("keyType").orNull(),
                        )
                    )
                }
            },
        )
    }

    val ul = o.optJSONObject("ultralight")?.let { u ->
        UltralightDump(
            type = u.optString("type", "MIFARE Ultralight"),
            pages = buildList {
                val arr = u.optJSONArray("pages") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val p = arr.getJSONObject(i)
                    add(
                        PageData(
                            index = p.optInt("index", i),
                            hex = p.optString("hex", ""),
                            readable = p.optBoolean("readable", false),
                        )
                    )
                }
            },
        )
    }

    return NfcCard(
        id = o.getString("id"),
        name = o.optString("name", "未命名卡片"),
        createdAt = o.optLong("createdAt", 0L),
        uidHex = o.optString("uid", ""),
        techList = techs,
        tagType = o.optString("tagType", "未知卡片"),
        sizeBytes = o.optInt("sizeBytes", 0),
        atqaHex = o.optString("atqa").orNull(),
        sakHex = o.optString("sak").orNull(),
        historicalBytesHex = o.optString("historical").orNull(),
        ndefRecords = ndef,
        mifareClassic = mc,
        ultralight = ul,
    )
}
