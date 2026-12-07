package com.jarvis.assistant.brain

import com.jarvis.assistant.tools.ToolSpec
import org.json.JSONObject

data class BrainToolCall(
    val id: String,
    val name: String,
    val args: JSONObject
)

data class BrainToolResult(
    val callId: String,
    val toolName: String,
    val resultJson: String,
    val imageBase64Jpeg: String? = null
)

sealed class BrainMessage {
    data class UserText(val text: String) : BrainMessage()
    data class AssistantTurn(
        val text: String?,
        val toolCalls: List<BrainToolCall> = emptyList()
    ) : BrainMessage()
    data class ToolResultsTurn(val results: List<BrainToolResult>) : BrainMessage()
}

data class BrainResponse(
    val text: String?,
    val toolCalls: List<BrainToolCall>
)

interface AiProvider {
    suspend fun generateTurn(
        systemPrompt: String,
        messages: List<BrainMessage>,
        tools: List<ToolSpec>
    ): Result<BrainResponse>
}
