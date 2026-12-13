package com.example.noc.engine

import com.example.noc.transport.RemoteOperationParams
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase 7C.2-E.3-C.2: persistence codec for explicit remote device mappings.
 *
 * Mappings contain configuration identifiers and the closed typed operation
 * set only — there is intentionally no field that can carry a credential,
 * token, or arbitrary command. Decoding is fail-closed per entry: malformed,
 * invalid, or [RemoteDeviceMapping]-violating entries are dropped (never
 * repaired or guessed), duplicate node ids keep the first entry, and blank
 * input decodes to the empty map (the default: no automatic mappings).
 */
object RemoteDeviceMappingCodec {

    fun encode(mappings: Map<String, RemoteDeviceMapping>): String {
        val arr = JSONArray()
        for ((nodeId, m) in mappings.toSortedMap()) {
            val o = JSONObject()
                .put("nodeId", nodeId)
                .put("remoteDeviceId", m.remoteDeviceId)
                .put("companyId", m.companyId)
                .put("siteId", m.siteId)
                .put("gatewayId", m.gatewayId ?: "")
                .put("onuId", m.onuId ?: "")
                .put("op", m.params.wire)
            when (val p = m.params) {
                is RemoteOperationParams.RouterOsRead -> o.put("path", p.path).put("query", p.query ?: "")
                is RemoteOperationParams.RouterOsRestRead -> o.put("path", p.path).put("query", p.query ?: "")
                is RemoteOperationParams.SnmpGet -> o.put("oid", p.oid)
                is RemoteOperationParams.SnmpWalk -> o.put("rootOid", p.rootOid).put("maxEntries", p.maxEntries)
                is RemoteOperationParams.SshRead -> o.put("readingKey", p.readingKey)
                is RemoteOperationParams.CpeTelemetry -> o.put("section", p.section)
                RemoteOperationParams.OntOptical -> Unit
            }
            arr.put(o)
        }
        return arr.toString()
    }

    fun decode(json: String?): Map<String, RemoteDeviceMapping> {
        if (json.isNullOrBlank()) return emptyMap()
        val arr = try {
            JSONArray(json)
        } catch (_: Exception) {
            return emptyMap()
        }
        val out = LinkedHashMap<String, RemoteDeviceMapping>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val nodeId = o.optString("nodeId").trim()
            if (nodeId.isBlank() || out.containsKey(nodeId)) continue
            val params = decodeParams(o) ?: continue
            val mapping = try {
                RemoteDeviceMapping(
                    remoteDeviceId = o.optString("remoteDeviceId").trim(),
                    companyId = o.optString("companyId").trim(),
                    siteId = o.optString("siteId").trim(),
                    gatewayId = o.optString("gatewayId").trim().takeIf { it.isNotBlank() },
                    onuId = o.optString("onuId").trim().takeIf { it.isNotBlank() },
                    params = params
                )
            } catch (_: Exception) {
                continue
            }
            out[nodeId] = mapping
        }
        return out
    }

    private fun decodeParams(o: JSONObject): RemoteOperationParams? {
        val params: RemoteOperationParams = when (o.optString("op")) {
            "routeros_read" -> RemoteOperationParams.RouterOsRead(
                path = o.optString("path"),
                query = o.optString("query").takeIf { it.isNotBlank() }
            )
            "routeros_rest_read" -> RemoteOperationParams.RouterOsRestRead(
                path = o.optString("path"),
                query = o.optString("query").takeIf { it.isNotBlank() }
            )
            "snmp_get" -> RemoteOperationParams.SnmpGet(oid = o.optString("oid"))
            "snmp_walk" -> RemoteOperationParams.SnmpWalk(
                rootOid = o.optString("rootOid"),
                maxEntries = o.optInt("maxEntries", 100)
            )
            "ssh_read" -> RemoteOperationParams.SshRead(readingKey = o.optString("readingKey"))
            "cpe_telemetry_read" -> RemoteOperationParams.CpeTelemetry(
                section = o.optString("section", "all")
            )
            "ont_optical_read" -> RemoteOperationParams.OntOptical
            else -> return null
        }
        return if (params.validate() == null) params else null
    }

    /**
     * Duplicate rule for the settings surface: one remote device per
     * (company, site) may be mapped by several nodes only if the operation
     * differs — the same (companyId, siteId, remoteDeviceId, operation)
     * pair claimed by another node is a duplicate. Returns true when
     * [candidate] (for [candidateNodeId]) collides with an existing entry
     * other than the node being edited.
     */
    fun isDuplicate(
        existing: Map<String, RemoteDeviceMapping>,
        candidateNodeId: String,
        candidate: RemoteDeviceMapping
    ): Boolean = existing.any { (nodeId, m) ->
        nodeId != candidateNodeId &&
            m.companyId == candidate.companyId &&
            m.siteId == candidate.siteId &&
            m.remoteDeviceId == candidate.remoteDeviceId &&
            m.params.wire == candidate.params.wire
    }
}
