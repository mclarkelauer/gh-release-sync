package io.github.mclarkelauer.ghreleasesync.auth

import io.github.mclarkelauer.ghreleasesync.BuildConfig
import io.github.mclarkelauer.ghreleasesync.data.remote.github.GitHubApi
import io.github.mclarkelauer.ghreleasesync.settings.SettingsStore
import kotlinx.coroutines.CancellationException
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

/** How a device-flow sign-in ended. Network failures are thrown, not returned. */
enum class DeviceFlowResult { SUCCESS, DENIED, EXPIRED, FAILED }

/** What to do after one poll of the token endpoint that returned no token. */
internal sealed interface PollStep {
    data object KeepWaiting : PollStep
    data class SlowDown(val newIntervalSec: Int) : PollStep
    data class Finish(val result: DeviceFlowResult) : PollStep
}

/** Maps a token-endpoint error code to the next step. Pure, for unit tests. */
internal fun pollStep(error: String?, serverInterval: Int?, currentIntervalSec: Int): PollStep = when (error) {
    "authorization_pending" -> PollStep.KeepWaiting
    // GitHub asks clients to add 5 seconds on slow_down; trust its interval when it sends one.
    "slow_down" -> PollStep.SlowDown(serverInterval ?: (currentIntervalSec + 5))
    "access_denied" -> PollStep.Finish(DeviceFlowResult.DENIED)
    "expired_token" -> PollStep.Finish(DeviceFlowResult.EXPIRED)
    else -> PollStep.Finish(DeviceFlowResult.FAILED)
}

/** True when the build carries a real OAuth client ID, not the blank or placeholder default. */
fun isClientIdConfigured(clientId: String): Boolean =
    clientId.isNotBlank() && clientId.trim() != CLIENT_ID_PLACEHOLDER

internal const val CLIENT_ID_PLACEHOLDER = "REPLACE_WITH_YOUR_CLIENT_ID"

@Singleton
class DeviceFlowAuth @Inject constructor(
    private val api: GitHubOAuthApi,
    private val gitHubApi: GitHubApi,
    private val settings: SettingsStore,
) {
    /** False when the build has no usable OAuth client ID, so sign-in cannot work. */
    val isConfigured: Boolean get() = isClientIdConfigured(BuildConfig.GITHUB_CLIENT_ID)

    /** Step 1: get the code the user types in at [DeviceCodeResponse.verificationUri]. */
    suspend fun start(): DeviceCodeResponse = api.requestDeviceCode(BuildConfig.GITHUB_CLIENT_ID)

    /**
     * Step 2: poll until the user approves, denies, or the code expires. Stores the token on
     * success. Cancel the calling coroutine to stop polling.
     */
    suspend fun awaitToken(code: DeviceCodeResponse): DeviceFlowResult {
        var intervalSec = code.interval
        val deadline = System.currentTimeMillis() + code.expiresIn * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(intervalSec * 1000L)
            val resp = api.pollForToken(BuildConfig.GITHUB_CLIENT_ID, code.deviceCode)
            if (resp.accessToken != null) {
                settings.setToken(resp.accessToken)
                return DeviceFlowResult.SUCCESS
            }
            when (val step = pollStep(resp.error, resp.interval, intervalSec)) {
                PollStep.KeepWaiting -> Unit
                is PollStep.SlowDown -> intervalSec = step.newIntervalSec
                is PollStep.Finish -> return step.result
            }
        }
        return DeviceFlowResult.EXPIRED
    }

    /** Login name of the signed-in user, or null if signed out or the lookup fails. */
    suspend fun currentLogin(): String? {
        if (settings.currentToken().isNullOrBlank()) return null
        return try {
            gitHubApi.currentUser().login
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    suspend fun signOut() = settings.setToken(null)
}
