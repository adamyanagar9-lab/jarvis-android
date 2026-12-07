package com.jarvis.assistant.brain

import com.jarvis.assistant.tools.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Gemini REST API provider (v1beta generateContent) with native function calling
 * and multimodal screenshot understanding. API key is sent in x-goog-api-key header.
 */
class GeminiProvider(
    private val apiKey: String,
    private val model: String
) : AiProvider {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    override suspend fun generateTurn(
        systemPrompt: String,
        messages: List<BrainMessage>,
        tools: List<ToolSpec>
    ): Result<BrainResponse> = withContext(Dispatchers.IO) {
        try {
            val contents = JSONArray()
            for (msg in messages) {
                when (msg) {
                    is BrainMessage.UserText -> {
                        contents.put(JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
                        })
                    }
                    is BrainMessage.AssistantTurn -> {
                        val parts = JSONArray()
                        if (!msg.text.isNullOrBlank()) {
                            parts.put(JSONObject().put("text", msg.text))
                        }
                        for (tc in msg.toolCalls) {
                            parts.put(JSONObject().apply {
                                put("functionCall", JSONObject().apply {
                                    put("name", tc.name)
                                    put("args", tc.args)
                                })
                            })
                        }
                        if (parts.length() > 0) {
                            contents.put(JSONObject().apply {
                                put("role", "model")
                                put("parts", parts)
                            })
                        }
                    }
                    is BrainMessage.ToolResultsTurn -> {
                        val parts = JSONArray()
                        val attachedImages = mutableListOf<String>()
                        for (res in msg.results) {
                            val parsedObj = try {
                                JSONObject(res.resultJson)
                            } catch (_: Exception) {
                                JSONObject().put("output", res.resultJson)
                            }
                            parts.put(JSONObject().apply {
                                put("functionResponse", JSONObject().apply {
                                    put("name", res.toolName)
                                    put("response", parsedObj)
                                })
                            })
                            if (!res.imageBase64Jpeg.isNullOrBlank()) {
                                attachedImages.add(res.imageBase64Jpeg)
                            }
                        }
                        contents.put(JSONObject().apply {
                            put("role", "user")
                            put("parts", parts)
                        })
                        if (attachedImages.isNotEmpty()) {
                            val imgParts = JSONArray().apply {
                                put(JSONObject().put("text", "Here is the captured phone screen image corresponding to analyze_screen."))
                                for (b64 in attachedImages) {
                                    put(JSONObject().put("inline_data", JSONObject().apply {
                                        put("mime_type", "image/jpeg")
                                        put("data", b64)
                                    }))
                                }
                            }
                            contents.put(JSONObject().apply {
                                put("role", "user")
                                put("parts", imgParts)
                            })
                        }
                    }
                }
            }

            val decls = JSONArray()
            for (t in tools) {
                decls.put(JSONObject().apply {
                    put("name", t.name)
                    put("description", t.description)
                    put("parameters", t.toJsonSchema())
                })
            }

            val bodyJson = JSONObject().apply {
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                })
                put("contents", contents)
                put("tools", JSONArray().put(JSONObject().put("function_declarations", decls)))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.5)
                    put("maxOutputTokens", 1024)
                })
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = parseApiError(raw) ?: "Gemini HTTP ${resp.code}"
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                parseGeminiResponse(raw)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseGeminiResponse(raw: String): Result<BrainResponse> {
        val root = JSONObject(raw)
        val candidates = root.optJSONArray("candidates")
            ?: return Result.failure(IllegalStateException("No candidates returned by Gemini"))
        if (candidates.length() == 0) {
            return Result.failure(IllegalStateException("Empty candidates from Gemini"))
        }
        val parts = candidates.getJSONObject(0)
            .optJSONObject("content")
            ?.optJSONArray("parts")
            ?: JSONArray()

        val textSb = StringBuilder()
        val calls = mutableListOf<BrainToolCall>()

        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            if (part.has("text")) {
                if (textSb.isNotEmpty()) textSb.append('\n')
                textSb.append(part.getString("text"))
            }
            if (part.has("functionCall")) {
                val fc = part.getJSONObject("functionCall")
                calls.add(
                    BrainToolCall(
                        id = UUID.randomUUID().toString(),
                        name = fc.getString("name"),
                        args = fc.optJSONObject("args") ?: JSONObject()
                    )
                )
            }
        }

        return Result.success(
            BrainResponse(
                text = textSb.toString().trim().ifBlank { null },
                toolCalls = calls
            )
        )
    }

    private fun parseApiError(raw: String): String? {
        return try {
            JSONObject(raw).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
