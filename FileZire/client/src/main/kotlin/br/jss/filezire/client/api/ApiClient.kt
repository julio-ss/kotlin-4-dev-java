package br.jss.filezire.client.api

import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.dto.AuditEntryDto
import br.jss.filezire.shared.dto.CategoryDto
import br.jss.filezire.shared.dto.ChangePasswordRequest
import br.jss.filezire.shared.dto.CreateUserRequest
import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.CreateVersionResponse
import br.jss.filezire.shared.dto.DiscontinueRequest
import br.jss.filezire.shared.dto.LoginRequest
import br.jss.filezire.shared.dto.NotificationDto
import br.jss.filezire.shared.dto.ProductDto
import br.jss.filezire.shared.dto.PublishRequest
import br.jss.filezire.shared.dto.RefreshRequest
import br.jss.filezire.shared.dto.ReleaseNotesDto
import br.jss.filezire.shared.dto.ReleaseNotesRevisionDto
import br.jss.filezire.shared.dto.ReservationDto
import br.jss.filezire.shared.dto.SaveCategoryRequest
import br.jss.filezire.shared.dto.SaveProductRequest
import br.jss.filezire.shared.dto.SearchResultDto
import br.jss.filezire.shared.dto.SubscriptionsDto
import br.jss.filezire.shared.dto.TokenPair
import br.jss.filezire.shared.dto.TransferHeaders
import br.jss.filezire.shared.dto.UnreadCountDto
import br.jss.filezire.shared.dto.UpdateReleaseNotesRequest
import br.jss.filezire.shared.dto.UpdateUserRequest
import br.jss.filezire.shared.dto.UploadStatusDto
import br.jss.filezire.shared.dto.UserDto
import br.jss.filezire.shared.dto.VersionCheckRequest
import br.jss.filezire.shared.dto.VersionCheckResponse
import br.jss.filezire.shared.dto.VersionDetailDto
import br.jss.filezire.shared.dto.VersionSummaryDto
import br.jss.filezire.shared.dto.FileDescriptor
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.IOException

val ClientJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * Falha de chamada à API. [code] nulo = falha de rede (servidor inacessível, conexão caiu).
 * [message] já vem em português para exibição.
 */
class ApiFailure(
    val code: ErrorCode?,
    override val message: String,
    val status: Int = 0,
    val error: ApiError? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {
    val isNetwork: Boolean get() = code == null
    val isRetryable: Boolean get() = isNetwork || status >= 500 || status == 429
}

/**
 * Cliente da API do FileZire. Mantém a sessão (tokens) e renova o token de acesso
 * automaticamente quando ele expira, inclusive no meio de uploads longos.
 */
class ApiClient(
    val baseUrl: String,
    private val tokenStore: TokenStore,
    engine: HttpClientEngine,
) : AutoCloseable {

    val http = HttpClient(engine) {
        expectSuccess = false
        install(ContentNegotiation) { json(ClientJson) }
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 120_000
        }
        install(WebSockets) { pingIntervalMillis = 30_000 }
    }

    private val _session = MutableStateFlow<TokenPair?>(null)
    val session: StateFlow<TokenPair?> = _session.asStateFlow()
    val currentUser: UserDto? get() = _session.value?.user

    private val refreshMutex = Mutex()

    /** Chamado quando a sessão não pode mais ser renovada (precisa logar de novo). */
    var onSessionExpired: () -> Unit = {}

    // ---------- sessão ----------

    suspend fun login(login: String, password: String): TokenPair =
        raw(HttpMethod.Post, "/auth/login") { json(LoginRequest(login, password)) }.ok<TokenPair>().also(::setSession)

    /** Tenta retomar a sessão salva no disco. Retorna false se não houver sessão válida. */
    suspend fun resume(): Boolean {
        val saved = tokenStore.load(baseUrl) ?: return false
        return try {
            refresh(saved)
            true
        } catch (e: ApiFailure) {
            if (!e.isNetwork) tokenStore.clear(baseUrl)
            if (e.isNetwork) throw e
            false
        }
    }

    suspend fun logout() {
        val refresh = _session.value?.refreshToken
        _session.value = null
        tokenStore.clear(baseUrl)
        if (refresh != null) runCatching { raw(HttpMethod.Post, "/auth/logout") { json(RefreshRequest(refresh)) } }
    }

    suspend fun changePassword(current: String, new: String): TokenPair =
        authed(HttpMethod.Post, "/auth/change-password") { json(ChangePasswordRequest(current, new)) }.ok<TokenPair>().also(::setSession)

    private fun setSession(t: TokenPair) {
        _session.value = t
        tokenStore.save(baseUrl, t.refreshToken)
    }

    private suspend fun refresh(refreshToken: String) {
        val res = raw(HttpMethod.Post, "/auth/refresh") { json(RefreshRequest(refreshToken)) }
        setSession(res.ok())
    }

    // ---------- catálogo / versões ----------

    suspend fun categories(): List<CategoryDto> = get("/categories")
    suspend fun products(categoryId: String, includeInactive: Boolean = false): List<ProductDto> =
        get("/categories/$categoryId/products" + if (includeInactive) "?includeInactive=true" else "")
    suspend fun product(id: String): ProductDto = get("/products/$id")
    suspend fun versions(productId: String): List<VersionSummaryDto> = get("/products/$productId/versions")
    suspend fun version(id: String): VersionDetailDto = get("/versions/$id")
    suspend fun revisions(id: String): List<ReleaseNotesRevisionDto> = get("/versions/$id/release-notes/revisions")
    suspend fun check(productId: String, number: String, files: List<FileDescriptor>): VersionCheckResponse =
        post("/versions/check", VersionCheckRequest(productId, number, files))
    suspend fun createVersion(req: CreateVersionRequest): CreateVersionResponse = post("/versions", req)
    suspend fun saveReleaseNotes(versionId: String, notes: ReleaseNotesDto, reason: String? = null) {
        authed(HttpMethod.Put, "/versions/$versionId/release-notes") { json(UpdateReleaseNotesRequest(notes, reason)) }.okUnit()
    }
    suspend fun publish(versionId: String, reservation: ReservationDto? = null): VersionDetailDto =
        post("/versions/$versionId/publish", PublishRequest(reservation))
    suspend fun discontinue(versionId: String, reason: String): VersionDetailDto =
        post("/versions/$versionId/discontinue", DiscontinueRequest(reason))
    suspend fun changeReleaseType(versionId: String, type: br.jss.filezire.shared.ReleaseType, reason: String): VersionDetailDto =
        post("/versions/$versionId/release-type", br.jss.filezire.shared.dto.ChangeReleaseTypeRequest(type, reason))
    suspend fun deleteDraft(versionId: String) = authed(HttpMethod.Delete, "/versions/$versionId").okUnit()
    suspend fun search(q: String): List<SearchResultDto> = get("/search?q=${q.encodeURLParameter()}")

    // ---------- transferências ----------

    suspend fun uploadStatus(uploadId: String): UploadStatusDto = get("/uploads/$uploadId")
    suspend fun putPart(uploadId: String, part: Int, bytes: ByteArray, sha256: String) {
        authed(HttpMethod.Put, "/uploads/$uploadId/parts/$part") {
            header(TransferHeaders.PART_SHA256, sha256)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }.okUnit()
    }
    suspend fun completeUpload(uploadId: String): UploadStatusDto = postEmpty("/uploads/$uploadId/complete")
    suspend fun restartUpload(uploadId: String): UploadStatusDto = postEmpty("/uploads/$uploadId/restart")

    /**
     * Baixa a partir de [offset]. [consume] recebe o status (200 = do início, 206 = parcial),
     * o hash informado pelo servidor e o canal do corpo.
     */
    suspend fun <T> download(fileId: String, offset: Long, consume: suspend (status: Int, sha256: String?, body: ByteReadChannel) -> T): T {
        suspend fun prepared(at: String?) =
            http.prepareRequest {
                method = HttpMethod.Get
                url(baseUrl.trimEnd('/') + "/files/$fileId")
                at?.let { bearerAuth(it) }
                if (offset > 0) header(HttpHeaders.Range, "bytes=$offset-")
                timeout { requestTimeoutMillis = null }
            }
        return network {
            var used = _session.value?.accessToken
            var result: Result<T>? = null
            for (attempt in 0..1) {
                val retry = prepared(used).execute { res ->
                    if (res.status == HttpStatusCode.Unauthorized && attempt == 0) return@execute true
                    if (!res.status.isSuccess()) throw res.failure()
                    result = Result.success(consume(res.status.value, res.headers[TransferHeaders.FILE_SHA256], res.bodyAsChannel()))
                    false
                }
                if (!retry) break
                renewAfter401(used)
                used = _session.value?.accessToken
            }
            result!!.getOrThrow()
        }
    }

    // ---------- notificações ----------

    suspend fun subscriptions(): List<String> = get<SubscriptionsDto>("/subscriptions").categoryIds
    suspend fun setSubscriptions(ids: List<String>): List<String> =
        authed(HttpMethod.Put, "/subscriptions") { json(SubscriptionsDto(ids)) }.ok<SubscriptionsDto>().categoryIds
    suspend fun notifications(unreadOnly: Boolean = false): List<NotificationDto> = get("/notifications" + if (unreadOnly) "?unread=true" else "")
    suspend fun unreadCount(): Long = get<UnreadCountDto>("/notifications/unread-count").unread
    suspend fun markRead(id: String) = authed(HttpMethod.Post, "/notifications/$id/read").okUnit()
    suspend fun markAllRead() = authed(HttpMethod.Post, "/notifications/read-all").okUnit()

    /** URL ws(s):// para o canal de eventos. */
    fun eventsUrl(): String = URLBuilder(baseUrl.trimEnd('/') + "/events").apply {
        protocol = if (protocol.name == "https") io.ktor.http.URLProtocol.WSS else io.ktor.http.URLProtocol.WS
    }.buildString()

    /** Token de acesso válido para abrir o WebSocket (renova se necessário). */
    suspend fun freshAccessToken(): String {
        unreadCount() // força renovação se o token expirou
        return _session.value?.accessToken ?: throw ApiFailure(ErrorCode.UNAUTHORIZED, "Sessão expirada", 401)
    }

    // ---------- administração ----------

    suspend fun users(): List<UserDto> = get("/admin/users")
    suspend fun createUser(req: CreateUserRequest): UserDto = post("/admin/users", req)
    suspend fun updateUser(id: String, req: UpdateUserRequest): UserDto =
        authed(HttpMethod.Put, "/admin/users/$id") { json(req) }.ok()
    suspend fun createCategory(req: SaveCategoryRequest): CategoryDto = post("/categories", req)
    suspend fun updateCategory(id: String, req: SaveCategoryRequest): CategoryDto =
        authed(HttpMethod.Put, "/categories/$id") { json(req) }.ok()
    suspend fun createProduct(req: SaveProductRequest): ProductDto = post("/products", req)
    suspend fun updateProduct(id: String, req: SaveProductRequest): ProductDto =
        authed(HttpMethod.Put, "/products/$id") { json(req) }.ok()
    suspend fun defaultSubscriptions(): List<String> = get<SubscriptionsDto>("/admin/default-subscriptions").categoryIds
    suspend fun setDefaultSubscriptions(ids: List<String>): List<String> =
        authed(HttpMethod.Put, "/admin/default-subscriptions") { json(SubscriptionsDto(ids)) }.ok<SubscriptionsDto>().categoryIds
    suspend fun audit(before: Long? = null): List<AuditEntryDto> = get("/admin/audit?limit=200" + (before?.let { "&before=$it" } ?: ""))

    // ---------- infraestrutura ----------

    private suspend inline fun <reified T> get(path: String): T = authed(HttpMethod.Get, path).ok()

    private suspend inline fun <reified T, reified B : Any> post(path: String, body: B): T =
        authed(HttpMethod.Post, path) { json(body) }.ok()

    private suspend inline fun <reified T> postEmpty(path: String): T = authed(HttpMethod.Post, path).ok()

    // reified: o Ktor precisa do tipo concreto para serializar (com Any o corpo sairia vazio).
    private inline fun <reified B : Any> HttpRequestBuilder.json(body: B) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    // Atenção: não chamar o parâmetro de "build" — HttpRequestBuilder tem um método build() que teria precedência.
    private suspend fun raw(method: HttpMethod, path: String, configure: HttpRequestBuilder.() -> Unit = {}): HttpResponse = network {
        http.request {
            this.method = method
            url(baseUrl.trimEnd('/') + path)
            configure(this)
        }
    }

    /** Requisição autenticada; em 401 renova o token uma vez e repete. */
    suspend fun authed(method: HttpMethod, path: String, configure: HttpRequestBuilder.() -> Unit = {}): HttpResponse {
        val used = _session.value?.accessToken ?: throw ApiFailure(ErrorCode.UNAUTHORIZED, "Faça login para continuar", 401)
        val first = raw(method, path) { bearerAuth(used); configure(this) }
        if (first.status != HttpStatusCode.Unauthorized) return first
        renewAfter401(used)
        return raw(method, path) { bearerAuth(_session.value!!.accessToken); configure(this) }
    }

    private suspend fun renewAfter401(usedAccessToken: String?) {
        refreshMutex.withLock {
            val current = _session.value ?: throw expired()
            if (current.accessToken != usedAccessToken) return // outra chamada já renovou
            try {
                refresh(current.refreshToken)
            } catch (e: ApiFailure) {
                if (!e.isNetwork) {
                    _session.value = null
                    tokenStore.clear(baseUrl)
                    onSessionExpired()
                    throw expired()
                }
                throw e
            }
        }
    }

    private fun expired() = ApiFailure(ErrorCode.UNAUTHORIZED, "Sessão expirada. Faça login novamente.", 401)

    private suspend fun <T> network(block: suspend () -> T): T = try {
        block()
    } catch (e: ApiFailure) {
        throw e
    } catch (e: IOException) {
        throw ApiFailure(null, "Sem conexão com o servidor (${e.message ?: e::class.simpleName})", cause = e)
    } catch (e: io.ktor.client.plugins.HttpRequestTimeoutException) {
        throw ApiFailure(null, "O servidor demorou demais para responder", cause = e)
    } catch (e: java.nio.channels.UnresolvedAddressException) {
        throw ApiFailure(null, "Endereço do servidor não encontrado", cause = e)
    }

    override fun close() = http.close()
}

suspend inline fun <reified T> HttpResponse.ok(): T {
    if (!status.isSuccess()) throw failure()
    return body()
}

suspend fun HttpResponse.okUnit() {
    if (!status.isSuccess()) throw failure()
}

suspend fun HttpResponse.failure(): ApiFailure {
    val err = runCatching { body<ApiError>() }.getOrNull()
    return if (err != null) ApiFailure(err.code, err.message, status.value, err)
    else ApiFailure(ErrorCode.INTERNAL, "Erro inesperado do servidor (HTTP ${status.value})", status.value)
}
