package com.jarvis.assistant

import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSchemaTest {

    @Test
    fun generatesValidJsonSchema() {
        val spec = ToolSpec(
            name = "set_alarm",
            description = "Set an alarm",
            params = listOf(
                ToolParam("hour", "integer", "Hour 0-23", required = true),
                ToolParam("label", "string", "Label", required = false)
            )
        )
        val schema = spec.toJsonSchema()
        assertEquals("object", schema.getString("type"))
        val props = schema.getJSONObject("properties")
        assertTrue(props.has("hour"))
        assertTrue(props.has("label"))
        val req = schema.getJSONArray("required")
        assertEquals(1, req.length())
        assertEquals("hour", req.getString(0))
    }
}
