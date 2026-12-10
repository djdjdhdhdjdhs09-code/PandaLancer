package com.panda.lancer.data

import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

object AuthConfig {
    const val MS_CLIENT_ID = ""
}

data class DeviceCode(val userCode: String, val verificationUri: String, val deviceCode: String, val intervalSec: Int, val expiresInSec: Int)

data class McSession(val name: String, val uuid: String, val accessToken: String)

object OfflineAccount {
    fun uuidFor(name: String): String =
        java.util.UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray(Charsets.UTF_8)).toString()
}

class MicrosoftAuth(private val clientId: String = AuthConfig.MS_CLIENT_ID) {
    private val form = "application/x-www-form-urlencoded"
    private val json = "application/json"
    private val tokenUrl = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"

    fun requestDeviceCode(): DeviceCode {
        require(clientId.isNotBlank()) { "Microsoft client ID is empty. Set AuthConfig.MS_CLIENT_ID." }
        val (code, text) = Http.post(
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode",
            "client_id=$clientId&scope=XboxLive.signin%20offline_access", form,
        )
        check(code == 200) { "Device code request failed: $text" }
        val j = JSONObject(text)
        return DeviceCode(j.getString("user_code"), j.getString("verification_uri"), j.getString("device_code"), j.optInt("interval", 5), j.optInt("expires_in", 900))
    }

    suspend fun pollForSession(dc: DeviceCode): McSession {
        val deadline = System.currentTimeMillis() + dc.expiresInSec * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(dc.intervalSec * 1000L)
            val (code, text) = Http.post(
                tokenUrl,
                "grant_type=urn:ietf:params:oauth:grant-type:device_code&client_id=$clientId&device_code=${dc.deviceCode}", form,
            )
            val j = JSONObject(text)
            if (code == 200) return exchange(j.getString("access_token"))
            val err = j.optString("error")
            if (err != "authorization_pending" && err != "slow_down") error("Microsoft login failed: $err")
        }
        error("Device code expired before sign-in completed")
    }

    private fun exchange(msToken: String): McSession {
        val xblBody = JSONObject()
            .put("Properties", JSONObject().put("AuthMethod", "RPS").put("SiteName", "user.auth.xboxlive.com").put("RpsTicket", "d=$msToken"))
            .put("RelyingParty", "http://auth.xboxlive.com").put("TokenType", "JWT")
        val xbl = postOk("https://user.auth.xboxlive.com/user/authenticate", xblBody)
        val xblToken = xbl.getString("Token")
        val uhs = xbl.getJSONObject("DisplayClaims").getJSONArray("xui").getJSONObject(0).getString("uhs")

        val xstsBody = JSONObject()
            .put("Properties", JSONObject().put("SandboxId", "RETAIL").put("UserTokens", JSONArray().put(xblToken)))
            .put("RelyingParty", "rp://api.minecraftservices.com/").put("TokenType", "JWT")
        val xsts = postOk("https://xsts.auth.xboxlive.com/xsts/authorize", xstsBody).getString("Token")

        val mc = postOk(
            "https://api.minecraftservices.com/authentication/login_with_xbox",
            JSONObject().put("identityToken", "XBL3.0 x=$uhs;$xsts"),
        ).getString("access_token")

        val profile = JSONObject(Http.getText("https://api.minecraftservices.com/minecraft/profile", mapOf("Authorization" to "Bearer $mc")))
        val raw = profile.getString("id")
        val dashed = "${raw.substring(0, 8)}-${raw.substring(8, 12)}-${raw.substring(12, 16)}-${raw.substring(16, 20)}-${raw.substring(20)}"
        return McSession(profile.getString("name"), dashed, mc)
    }

    private fun postOk(url: String, body: JSONObject): JSONObject {
        val (code, text) = Http.post(url, body.toString(), json)
        check(code == 200) { "Auth step failed ($code) at $url: $text" }
        return JSONObject(text)
    }
}
