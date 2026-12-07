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
 * Anthropic Claude Messages API provider with native tool_use and vision support.
 */
class ClaudeProvider(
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
            val msgsJson = JSONArray()
            for (msg in messages) {
                when (msg) {
                    is BrainMessage.UserText -> {
                        msgsJson.put(JSONObject().apply {
                            put("role", "user")
                            put("content", msg.text)
                        })
                    }
                    is BrainMessage.AssistantTurn -> {
                        val contentArr = JSONArray()
                        if (!msg.text.isNullOrBlank()) {
                            contentArr.put(JSONObject().apply {
                                put("type", "text")
                                put("text", msg.text)
                            })
                        }
                        for (tc in msg.toolCalls) {
                            contentArr.put(JSONObject().apply {
                                put("type", "tool_use")
                                put("id", tc.id)
                                put("name", tc.name)
                                put("input", tc.args)
                            })
                        }
                        msgsJson.put(JSONObject().apply {
                            put("role", "assistant")
                            put("content", contentArr)
                        })
                    }
                    is BrainMessage.ToolResultsTurn -> {
                        val contentArr = JSONArray()
                        for (res in msg.results) {
                            val toolResultContent = if (!res.imageBase64Jpeg.isNullOrBlank()) {
                                JSONArray().apply {
                                    put(JSONObject().apply {
                                        put("type", "text")
                                        put("text", res.resultJson)
                                    })
                                    put(JSONObject().apply {
                                        put("type", "image")
                                        put("source", JSONObject().apply {
                                            put("type", "base64")
                                            put("media_type", "image/jpeg")
                                            put("data", res.imageBase64Jpeg)
                                        })
                                    })
                                }
                            } else {
                                res.resultJson
                            }
                            contentArr.put(JSONObject().apply {
                                put("type", "tool_result")
                                put("tool_use_id", res.callId)
                                put("content", toolResultContent)
                            })
                        }
                        msgsJson.put(JSONObject().apply {
                            put("role", "user")
                            put("content", contentArr)
                        })
                    }
                }
            }

            val toolsJson = JSONArray()
            for (t in tools) {
                toolsJson.put(JSONObject().apply {
                    put("name", t.name)
                    put("description", t.description)
                    put("input_schema", t.toJsonSchema())
                })
            }

            val body = JSONObject().apply {
                put("model", model)
                put("max_tokens", 1024)
                put("system", systemPrompt)
                put("messages", msgsJson)
                put("tools", toolsJson)
            }

            val req = Request.Builder()
                .url("https://api.anthropic.com/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("content-type", "application/json")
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
                    return@withContext Result.failure(IllegalStateException(err ?: "Claude HTTP ${resp.code}"))
                }

                val root = JSONObject(raw)
                val content = root.optJSONArray("content") ?: JSONArray()
                val textSb = StringBuilder()
                val calls = mutableListOf<BrainToolCall>()
                for (i in 0 until content.length()) {
                    val block = content.getJSONObject(i)
                    when (block.optString("type")) {
                        "text" -> {
                            if (textSb.isNotEmpty()) textSb.append('\n')
                            textSb.append(block.optString("text"))
                        }
                        "tool_use" -> {
                            calls.add(
                                BrainToolCall(
                                    id = block.getString("id"),
                                    name = block.getString("name"),
                                    args = block.optJSONObject("input") ?: JSONObject()
                                )
                            )
                        }
                    }
                }
                Result.success(BrainResponse(textSb.toString().trim().ifBlank { null }, calls))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
