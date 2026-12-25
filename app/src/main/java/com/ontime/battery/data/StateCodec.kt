package com.ontime.battery.data

import com.ontime.battery.core.*
import org.json.JSONObject

/** Saves the running state so tracking survives an app kill or reboot. */
object StateCodec {
    /** Version 1 counted screen-off time as screen-on when Android delayed the app's events. */
    private const val VERSION = 2

    fun needsRepair(text: String) = JSONObject(text).optInt("v", 1) < 2

    fun encodeCharge(c: ChargeLog): String = JSONObject().apply {
        put("start", c.start); put("startLevel", c.startLevel); put("type", c.type)
        put("end", c.end); put("endLevel", c.endLevel); put("maxTempC", c.maxTempC.toDouble())
        put("hotMs", c.hotMs); put("peakW", c.peakW); c.nowW?.let { put("nowW", it) }
        put("wh", c.wh); put("chargeMs", c.chargeMs); put("markWall", c.markWall)
        c.markUah?.let { put("markUah", it) }; c.fullAt?.let { put("fullAt", it) }
        put("alarmed", c.alarmed); put("reminded", c.reminded)
    }.toString()

    fun decodeCharge(text: String): ChargeLog = JSONObject(text).run {
        ChargeLog(
            getLong("start"), getInt("startLevel"), getInt("type"), getLong("end"), getInt("endLevel"),
            getDouble("maxTempC").toFloat(), getLong("hotMs"), getDouble("peakW"),
            if (has("nowW")) getDouble("nowW") else null, getDouble("wh"), getLong("chargeMs"), getLong("markWall"),
            if (has("markUah")) getLong("markUah") else null, if (has("fullAt")) getLong("fullAt") else null,
            getBoolean("alarmed"), getBoolean("reminded"),
        )
    }

    fun encode(s: EngineState): String = JSONObject().apply {
        s.last?.let { r ->
            put("last", JSONObject().apply {
                put("elapsed", r.elapsed); put("wall", r.wall); put("boot", r.boot)
                put("level", r.level); put("plugged", r.plugged); put("full", r.full)
                put("screenOn", r.screenOn); r.uah?.let { put("uah", it) }
            })
        }
        s.session?.let { x ->
            put("session", JSONObject().apply {
                put("trigger", x.trigger.name); put("start", x.start); put("startLevel", x.startLevel)
                put("end", x.end); put("endLevel", x.endLevel); put("onMs", x.onMs); put("offMs", x.offMs)
                put("onDrop", x.onDrop); put("offDrop", x.offDrop); put("gapDrop", x.gapDrop)
            })
        }
        s.charge?.let { c ->
            put("charge", JSONObject().apply {
                put("sl", c.startLevel); put("su", c.startUah); put("el", c.endLevel); put("eu", c.endUah); put("edge", c.edge)
            })
        }
        put("v", VERSION)
        s.fullUah?.let { put("fullUah", it) }
        put("fullSure", s.fullSure)
        put("armed", s.armed)
        put("pendOnMs", s.pendOnMs); put("pendOffMs", s.pendOffMs)
        put("pendOnUah", s.pendOnUah); put("pendOffUah", s.pendOffUah)
        put("fine", s.fineCounter)
        put("lifeOnMs", s.lifeOnMs); put("lifeOffMs", s.lifeOffMs)
        put("lifeOnDrop", s.lifeOnDrop); put("lifeOffDrop", s.lifeOffDrop)
        put("chargedPct", s.chargedPct)
    }.toString()

    fun decode(text: String): EngineState {
        val o = JSONObject(text)
        return EngineState(
            last = o.optJSONObject("last")?.let {
                Reading(
                    it.getLong("elapsed"), it.getLong("wall"), it.getInt("boot"), it.getInt("level"),
                    it.getBoolean("plugged"), it.getBoolean("full"), it.getBoolean("screenOn"),
                    if (it.has("uah")) it.getLong("uah") else null,
                )
            },
            session = o.optJSONObject("session")?.let {
                Session(
                    Trigger.valueOf(it.getString("trigger")), it.getLong("start"), it.getInt("startLevel"),
                    it.getLong("end"), it.getInt("endLevel"), it.getLong("onMs"), it.getLong("offMs"),
                    it.getDouble("onDrop"), it.getDouble("offDrop"), it.getDouble("gapDrop"),
                )
            },
            armed = o.getBoolean("armed"),
            pendOnMs = o.getLong("pendOnMs"), pendOffMs = o.getLong("pendOffMs"),
            pendOnUah = o.getLong("pendOnUah"), pendOffUah = o.getLong("pendOffUah"),
            fineCounter = o.getBoolean("fine"),
            lifeOnMs = o.getLong("lifeOnMs"), lifeOffMs = o.getLong("lifeOffMs"),
            lifeOnDrop = o.getDouble("lifeOnDrop"), lifeOffDrop = o.getDouble("lifeOffDrop"),
            chargedPct = o.getDouble("chargedPct"),
            charge = o.optJSONObject("charge")?.let {
                ChargeRun(it.getInt("sl"), it.getLong("su"), it.getInt("el"), it.getLong("eu"), it.optBoolean("edge"))
            },
            fullUah = if (o.has("fullUah")) o.getLong("fullUah") else null,
            fullSure = o.optBoolean("fullSure"),
        )
    }
}
