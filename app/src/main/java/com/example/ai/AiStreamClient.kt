package com.example.ai

import com.example.data.local.AiProviderEntity
import com.example.data.local.AiProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

sealed interface AiStreamEvent {
    data class Token(val text: String) : AiStreamEvent
    data object Completed : AiStreamEvent
    data class Error(val message: String) : AiStreamEvent
}

class AiStreamClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun streamCompletion(
        provider: AiProviderEntity,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
    ): Flow<AiStreamEvent> = callbackFlow {
        val type = runCatching { AiProviderType.valueOf(provider.providerType) }
            .getOrDefault(AiProviderType.OFFLINE_ANALYZER)

        val maxPromptChars = (provider.contextLimit * 3).coerceIn(2000, 32000)
        val clippedUserPrompt = if (userPrompt.length > maxPromptChars) {
            userPrompt.take(maxPromptChars) + "\n\n[Context truncated to fit ${provider.contextLimit} token limit]"
        } else {
            userPrompt
        }

        val request = runCatching {
            buildRequest(type, provider, apiKey, systemPrompt, clippedUserPrompt)
        }.getOrElse { err ->
            trySend(AiStreamEvent.Error(err.message ?: "Invalid AI provider configuration"))
            close()
            return@callbackFlow
        }

        val call = client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) {
                    trySend(AiStreamEvent.Error(e.message ?: "Network error contacting ${provider.name}"))
                }
                close()
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        val errBody = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                        trySend(
                            AiStreamEvent.Error(
                                "HTTP ${resp.code}: ${errBody.take(240).ifBlank { resp.message }}",
                            ),
                        )
                        close()
                        return
                    }

                    val body = resp.body
                    if (body == null) {
                        trySend(AiStreamEvent.Error("Empty response body"))
                        close()
                        return
                    }

                    try {
                        BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                if (call.isCanceled()) break
                                val trimmed = line?.trim().orEmpty()
                                if (!trimmed.startsWith("data:")) continue
                                val payload = trimmed.removePrefix("data:").trim()
                                if (payload == "[DONE]") break
                                if (payload.isEmpty()) continue

                                val chunk = extractToken(type, payload)
                                if (!chunk.isNullOrEmpty()) {
                                    trySend(AiStreamEvent.Token(chunk))
                                }
                            }
                        }
                        trySend(AiStreamEvent.Completed)
                    } catch (e: Exception) {
                        if (!call.isCanceled()) {
                            trySend(AiStreamEvent.Error(e.message ?: "Stream parsing error"))
                        }
                    } finally {
                        close()
                    }
                }
            }
        })

        awaitClose { call.cancel() }
    }

    suspend fun testConnection(provider: AiProviderEntity, apiKey: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val type = AiProviderType.valueOf(provider.providerType)
                if (type == AiProviderType.OFFLINE_ANALYZER) {
                    return@runCatching "Offline analyzer active (no network required)."
                }
                val base = provider.baseUrl.trimEnd('/')
                val url = when (type) {
                    AiProviderType.OPENAI, AiProviderType.LOCAL_OPENAI_SERVER -> "$base/models"
                    AiProviderType.ANTHROPIC -> "$base/v1/models"
                    AiProviderType.GOOGLE_GEMINI ->
                        "$base/v1beta/models?key=${apiKey.trim()}"
                    AiProviderType.OFFLINE_ANALYZER -> base
                }
                val reqBuilder = Request.Builder().url(url).get()
                when (type) {
                    AiProviderType.OPENAI, AiProviderType.LOCAL_OPENAI_SERVER -> {
                        if (apiKey.isNotBlank()) {
                            reqBuilder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
                        }
                    }
                    AiProviderType.ANTHROPIC -> {
                        reqBuilder.addHeader("x-api-key", apiKey.trim())
                        reqBuilder.addHeader("anthropic-version", "2023-06-01")
                    }
                    AiProviderType.GOOGLE_GEMINI, AiProviderType.OFFLINE_ANALYZER -> Unit
                }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error("HTTP ${resp.code}: ${resp.message}")
                    }
                    "Connected (${resp.code}) to ${provider.name}"
                }
            }
        }

    private fun buildRequest(
        type: AiProviderType,
        provider: AiProviderEntity,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
    ): Request {
        val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        val base = provider.baseUrl.trimEnd('/')

        return when (type) {
            AiProviderType.OPENAI, AiProviderType.LOCAL_OPENAI_SERVER -> {
                if (type == AiProviderType.OPENAI && apiKey.isBlank()) {
                    error("OpenAI API key is required. Add your key in AI Studio provider settings.")
                }
                val endpoint = if (base.endsWith("/v1")) "$base/chat/completions" else "$base/v1/chat/completions"
                val payload = buildJsonObject {
                    put("model", JsonPrimitive(provider.modelName))
                    put("stream", JsonPrimitive(true))
                    put(
                        "messages",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", JsonPrimitive("system"))
                                    put("content", JsonPrimitive(systemPrompt))
                                },
                            )
                            add(
                                buildJsonObject {
                                    put("role", JsonPrimitive("user"))
                                    put("content", JsonPrimitive(userPrompt))
                                },
                            )
                        },
                    )
                }.toString()

                val builder = Request.Builder()
                    .url(endpoint)
                    .post(payload.toRequestBody(jsonMediaType))
                if (apiKey.isNotBlank()) {
                    builder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
                }
                builder.build()
            }

            AiProviderType.ANTHROPIC -> {
                if (apiKey.isBlank()) {
                    error("Anthropic API key is required.")
                }
                val endpoint = "$base/v1/messages"
                val payload = buildJsonObject {
                    put("model", JsonPrimitive(provider.modelName))
                    put("max_tokens", JsonPrimitive(1024))
                    put("stream", JsonPrimitive(true))
                    put("system", JsonPrimitive(systemPrompt))
                    put(
                        "messages",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", JsonPrimitive("user"))
                                    put("content", JsonPrimitive(userPrompt))
                                },
                            )
                        },
                    )
                }.toString()

                Request.Builder()
                    .url(endpoint)
                    .addHeader("x-api-key", apiKey.trim())
                    .addHeader("anthropic-version", "2023-06-01")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
            }

            AiProviderType.GOOGLE_GEMINI -> {
                if (apiKey.isBlank()) {
                    error("Google Gemini API key is required.")
                }
                val endpoint = "$base/v1beta/models/${provider.modelName}:streamGenerateContent?alt=sse"
                val payload = buildJsonObject {
                    put(
                        "systemInstruction",
                        buildJsonObject {
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", JsonPrimitive(systemPrompt)) })
                                },
                            )
                        },
                    )
                    put(
                        "contents",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", JsonPrimitive("user"))
                                    put(
                                        "parts",
                                        buildJsonArray {
                                            add(buildJsonObject { put("text", JsonPrimitive(userPrompt)) })
                                        },
                                    )
                                },
                            )
                        },
                    )
                }.toString()

                Request.Builder()
                    .url(endpoint)
                    .addHeader("x-goog-api-key", apiKey.trim())
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
            }

            AiProviderType.OFFLINE_ANALYZER -> error("Offline analyzer does not use HTTP")
        }
    }

    private fun extractToken(type: AiProviderType, jsonPayload: String): String? {
        return runCatching {
            val obj = json.parseToJsonElement(jsonPayload).jsonObject
            when (type) {
                AiProviderType.OPENAI, AiProviderType.LOCAL_OPENAI_SERVER -> {
                    val choices = obj["choices"] as? JsonArray ?: return null
                    val first = choices.firstOrNull()?.jsonObject ?: return null
                    val delta = first["delta"] as? JsonObject ?: return null
                    delta["content"]?.jsonPrimitive?.contentOrNull
                }
                AiProviderType.ANTHROPIC -> {
                    val eventType = obj["type"]?.jsonPrimitive?.contentOrNull
                    if (eventType == "content_block_delta") {
                        val delta = obj["delta"]?.jsonObject
                        delta?.get("text")?.jsonPrimitive?.contentOrNull
                    } else {
                        null
                    }
                }
                AiProviderType.GOOGLE_GEMINI -> {
                    val candidates = obj["candidates"]?.jsonArray ?: return null
                    val first = candidates.firstOrNull()?.jsonObject ?: return null
                    val content = first["content"]?.jsonObject ?: return null
                    val parts = content["parts"]?.jsonArray ?: return null
                    parts.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                }
                AiProviderType.OFFLINE_ANALYZER -> null
            }
        }.getOrNull()
    }
}
