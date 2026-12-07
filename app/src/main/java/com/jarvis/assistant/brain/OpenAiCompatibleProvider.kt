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
import java.util.concurrent.TimeUnit

/**
 * OpenAI-compatible Chat Completions provider (works with Groq, OpenRouter, Together, etc.).
 */
class OpenAiCompatibleProvider(
    private val apiKey: String,
    private val model: String,
    private val baseUrl: String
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
            val msgs = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
            }

            for (msg in messages) {
                when (msg) {
                    is BrainMessage.UserText -> {
                        msgs.put(JSONObject().put("role", "user").put("content", msg.text))
                    }
                    is BrainMessage.AssistantTurn -> {
                        val obj = JSONObject().put("role", "assistant")
                        if (!msg.text.isNullOrBlank()) obj.put("content", msg.text) else obj.put("content", JSONObject.NULL)
                        if (msg.toolCalls.isNotEmpty()) {
                            val tcArr = JSONArray()
                            for (tc in msg.toolCalls) {
                                tcArr.put(JSONObject().apply {
                                    put("id", tc.id)
                                    put("type", "function")
                                    put("function", JSONObject().apply {
                                        put("name", tc.name)
                                        put("arguments", tc.args.toString())
                                    })
                                })
                            }
                            obj.put("tool_calls", tcArr)
                        }
                        msgs.put(obj)
                    }
                    is BrainMessage.ToolResultsTurn -> {
                        val images = mutableListOf<String>()
                        for (res in msg.results) {
                            msgs.put(JSONObject().apply {
                                put("role", "tool")
                                put("tool_call_id", res.callId)
                                put("content", res.resultJson)
                            })
                            if (!res.imageBase64Jpeg.isNullOrBlank()) {
                                images.add(res.imageBase64Jpeg)
                            }
                        }
                        if (images.isNotEmpty()) {
                            val parts = JSONArray().apply {
                                put(JSONObject().put("type", "text").put("text", "Captured screen image:"))
                                for (b64 in images) {
                                    put(JSONObject().apply {
                                        put("type", "image_url")
                                        put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
                                    })
                                }
                            }
                            msgs.put(JSONObject().put("role", "user").put("content", parts))
                        }
                    }
                }
            }

            val toolsArr = JSONArray()
            for (t in tools) {
                toolsArr.put(JSONObject().apply {
                    put("type", "function")
                    put("function", JSONObject().apply {
                        put("name", t.name)
                        put("description", t.description)
                        put("parameters", t.toJsonSchema())
                    })
                })
            }

            val body = JSONObject().apply {
                put("model", model)
                put("messages", msgs)
                put("tools", toolsArr)
                put("temperature", 0.5)
                put("max_tokens", 1024)
            }

            val endpoint = "${baseUrl.trimEnd('/')}/chat/completions"
            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = try {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    } catch (_: Exception) {
                        null
                    }
                    return@withContext Result.failure(IllegalStateException(err ?: "OpenAI-compat HTTP ${resp.code}"))
                }

                val root = JSONObject(raw)
                val choiceMsg = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                val text = choiceMsg.optString("content", "").takeIf { it.isNotBlank() && it != "null" }
                val calls = mutableListOf<BrainToolCall>()
                val tcArr = choiceMsg.optJSONArray("tool_calls")
                if (tcArr != null) {
                    for (i in 0 until tcArr.length()) {
                        val tc = tcArr.getJSONObject(i)
                        val fn = tc.getJSONObject("function")
                        val argsStr = fn.optString("arguments", "{}")
                        val argsObj = try { JSONObject(argsStr) } catch (_: Exception) { JSONObject() }
                        calls.add(BrainToolCall(tc.getString("id"), fn.getString("name"), argsObj))
                    }
                }
                Result.success(BrainResponse(text, calls))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
