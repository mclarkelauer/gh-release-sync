package io.github.mclarkelauer.ghreleasesync.auth

import io.github.mclarkelauer.ghreleasesync.BuildConfig
import io.github.mclarkelauer.ghreleasesync.settings.SettingsStore
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.Headers
import retrofit2.http.POST
import javax.inject.Inject
import javax.inject.Singleton

/**
 * GitHub OAuth device flow (https://docs.github.com/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps#device-flow).
 * Base URL: https://github.com/
 */
interface GitHubOAuthApi {
    @FormUrlEncoded
    @Headers("Accept: application/json")
    @POST("login/device/code")
    suspend fun requestDeviceCode(
        @Field("client_id") clientId: String,
        @Field("scope") scope: String = "",
    ): DeviceCodeResponse

    @FormUrlEncoded
    @Headers("Accept: application/json")
    @POST("login/oauth/access_token")
    suspend fun pollForToken(
        @Field("client_id") clientId: String,
        @Field("device_code") deviceCode: String,
        @Field("grant_type") grantType: String = "urn:ietf:params:oauth:grant-type:device_code",
    ): TokenResponse
}

@Serializable
data class DeviceCodeResponse(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri") val verificationUri: String,
    @SerialName("expires_in") val expiresIn: Int,
    val interval: Int = 5,
)

@Serializable
data class TokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    val error: String? = null,
    val interval: Int? = null,
)

@Singleton
class DeviceFlowAuth @Inject constructor(
    private val api: GitHubOAuthApi,
    private val settings: SettingsStore,
) {
    /** Step 1: get the code the user types in at [DeviceCodeResponse.verificationUri]. */
    suspend fun start(): DeviceCodeResponse = api.requestDeviceCode(BuildConfig.GITHUB_CLIENT_ID)

    /** Step 2: poll until the user approves, then store the token. Returns true on success. */
    suspend fun awaitToken(code: DeviceCodeResponse): Boolean {
        var intervalSec = code.interval
        val deadline = System.currentTimeMillis() + code.expiresIn * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(intervalSec * 1000L)
            val resp = api.pollForToken(BuildConfig.GITHUB_CLIENT_ID, code.deviceCode)
            when {
                resp.accessToken != null -> {
                    settings.setToken(resp.accessToken)
                    return true
                }
                resp.error == "authorization_pending" -> Unit
                resp.error == "slow_down" -> intervalSec = resp.interval ?: (intervalSec + 5)
                else -> return false // expired_token, access_denied, etc.
            }
        }
        return false
    }

    suspend fun signOut() = settings.setToken(null)
}
