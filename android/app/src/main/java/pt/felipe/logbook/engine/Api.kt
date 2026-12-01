package pt.felipe.logbook.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** The engine's HTTP API, the same one the web UI uses. */
class Api(private val base: String, private val token: String) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(150, TimeUnit.SECONDS)
        .build()

    class Error(val code: Int, message: String) : Exception(message)

    suspend fun get(path: String): JsonElement = call("GET", path, null)
    suspend fun post(path: String, body: JsonElement? = null): JsonElement = call("POST", path, body)
    suspend fun put(path: String, body: JsonElement? = null): JsonElement = call("PUT", path, body)
    suspend fun delete(path: String, body: JsonElement? = null): JsonElement = call("DELETE", path, body)

    /** Raw bytes, e.g. a PDF export or an attachment. */
    suspend fun bytes(path: String, method: String = "GET", body: JsonElement? = null): ByteArray =
        execute(request(method, path, body?.let { jsonBody(it) })).bytes

    /** A multipart form, as the web UI posts attachments and license records; the file is optional. */
    suspend fun upload(
        path: String, fields: Map<String, String>, fileField: String, fileName: String? = null,
        data: ByteArray? = null, mime: String = "application/octet-stream", method: String = "POST",
    ): JsonElement {
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
        fields.forEach { (k, v) -> b.addFormDataPart(k, v) }
        if (data != null) b.addFormDataPart(fileField, fileName ?: "file", data.toRequestBody(mime.toMediaType()))
        return parse(execute(request(method, path, b.build())).bytes)
    }

    private suspend fun call(method: String, path: String, body: JsonElement?): JsonElement =
        parse(execute(request(method, path, body?.let { jsonBody(it) })).bytes)

    private fun jsonBody(e: JsonElement) = e.toString().toRequestBody("application/json".toMediaType())

    private fun request(method: String, path: String, body: RequestBody?): Request =
        Request.Builder().url(base + path).header("X-Local-Token", token)
            .method(method, body ?: if (method == "GET") null else ByteArray(0).toRequestBody()).build()

    private class Response(val bytes: ByteArray)

    private suspend fun execute(r: Request): Response = withContext(Dispatchers.IO) {
        http.newCall(r).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    (json.parseToJsonElement(bytes.decodeToString()) as JsonObject)["message"]?.let { (it as JsonPrimitive).content }
                }.getOrNull() ?: bytes.decodeToString().ifBlank { resp.message }
                throw Error(resp.code, msg)
            }
            Response(bytes)
        }
    }

    private fun parse(b: ByteArray): JsonElement =
        if (b.isEmpty()) JsonNull else runCatching { json.parseToJsonElement(b.decodeToString()) }.getOrElse { JsonPrimitive(b.decodeToString()) }

    companion object {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
