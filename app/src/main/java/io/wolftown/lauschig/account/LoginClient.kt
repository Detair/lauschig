package io.wolftown.lauschig.account

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.wolftown.lauschig.absapi.AbsClientFactory
import io.wolftown.lauschig.absapi.auth.AbsUser
import io.wolftown.lauschig.absapi.auth.AuthApi
import io.wolftown.lauschig.absapi.auth.LoginRequest
import io.wolftown.lauschig.absapi.auth.LoginResponse
import io.wolftown.lauschig.absapi.auth.StatusResponse
import io.wolftown.lauschig.net.CleartextNotConfirmedException
import io.wolftown.lauschig.net.acceptingInsecureTls
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Logs in against a server address typed in setup (there is no account yet, so no [io.wolftown.lauschig.net.ApiProvider]).
 * [insecureTls]: the servers (`host:port`, [io.wolftown.lauschig.account.tlsKey]) whose certificate this one call does not
 * check, the form's https addresses while "Zertifikatsfehler akzeptieren" is on. Empty: strict, as everywhere else.
 */
interface LoginClient {
    suspend fun login(baseUrl: HttpUrl, request: LoginRequest, insecureTls: Set<String> = emptySet()): LoginResponse

    /** `GET /status` (no login): which sign-in methods the server offers. */
    suspend fun status(baseUrl: HttpUrl, insecureTls: Set<String> = emptySet()): StatusResponse

    /** `POST /auth/refresh`: a session handed over by the phone becomes this device's own (new access and refresh token). */
    suspend fun refresh(baseUrl: HttpUrl, refreshToken: String, insecureTls: Set<String> = emptySet()): LoginResponse

    /** `GET /api/me`: whose session [accessToken] is at a server the account is about to move to ([AddressChange]). */
    suspend fun me(baseUrl: HttpUrl, accessToken: String, insecureTls: Set<String> = emptySet()): AbsUser
}

/** Plain OkHttp client (no auth, no authenticator); 5 s overall per address so a dead local address falls through quickly. */
class AbsLoginClient @Inject constructor() : LoginClient {
    private val client = OkHttpClient.Builder()
        .callTimeout(5, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        // Credentials (a password or a refresh token) are sent exactly once, to the typed address: a redirect (e.g. https -> http) is never followed.
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun login(baseUrl: HttpUrl, request: LoginRequest, insecureTls: Set<String>): LoginResponse =
        api(baseUrl, insecureTls).login(request)

    override suspend fun status(baseUrl: HttpUrl, insecureTls: Set<String>): StatusResponse = api(baseUrl, insecureTls).status()

    // The same client as the password: the token, like the password, goes once and only to the address it was meant for.
    override suspend fun refresh(baseUrl: HttpUrl, refreshToken: String, insecureTls: Set<String>): LoginResponse =
        api(baseUrl, insecureTls).refresh(refreshToken)

    override suspend fun me(baseUrl: HttpUrl, accessToken: String, insecureTls: Set<String>): AbsUser =
        api(baseUrl, insecureTls).me("Bearer $accessToken")

    private fun api(baseUrl: HttpUrl, insecureTls: Set<String>): AuthApi {
        // Plain HTTP only to the very address that was confirmed for this attempt.
        val guarded = client.newBuilder().addNetworkInterceptor { chain ->
            val url = chain.request().url
            if (!url.isHttps && url.cleartextKey() != baseUrl.cleartextKey()) throw CleartextNotConfirmedException(url.host)
            chain.proceed(chain.request())
        }
        // Only for this call's servers; without any the client stays exactly the platform's.
        val set = insecureTls.toSet()
        if (set.isNotEmpty()) guarded.acceptingInsecureTls { set }
        return AbsClientFactory.retrofit(baseUrl, guarded.build()).create(AuthApi::class.java)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LoginModule {
    @Binds abstract fun loginClient(impl: AbsLoginClient): LoginClient
}
