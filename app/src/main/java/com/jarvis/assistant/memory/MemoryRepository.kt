package com.jarvis.assistant.memory

import org.json.JSONArray
import org.json.JSONObject

class MemoryRepository(private val db: JarvisDatabase) {

    private val memoryDao = db.memoryDao()
    private val taskDao = db.taskDao()
    private val conversationDao = db.conversationDao()

    // --- Memories ---
    suspend fun getAllMemories(): List<MemoryEntity> = memoryDao.getAll()

    suspend fun searchMemories(query: String): List<MemoryEntity> =
        if (query.isBlank()) memoryDao.getAll() else memoryDao.search(query.trim())

    suspend fun saveMemory(category: String, title: String, content: String): MemoryEntity {
        val now = System.currentTimeMillis()
        val entity = MemoryEntity(
            category = category.ifBlank { "fact" }.lowercase(),
            title = title.trim(),
            content = content.trim(),
            createdAt = now,
            updatedAt = now
        )
        val id = memoryDao.insert(entity)
        return entity.copy(id = id)
    }

    suspend fun updateMemory(id: Long, category: String, title: String, content: String): Boolean {
        val existing = memoryDao.getById(id) ?: return false
        memoryDao.update(
            existing.copy(
                category = category.ifBlank { existing.category }.lowercase(),
                title = title.trim().ifBlank { existing.title },
                content = content.trim(),
                updatedAt = System.currentTimeMillis()
            )
        )
        return true
    }

    suspend fun deleteMemory(id: Long): Boolean = memoryDao.deleteById(id) > 0

    suspend fun formatMemoriesForPrompt(limit: Int = 25): String {
        val memories = memoryDao.getAll().take(limit)
        if (memories.isEmpty()) return "No persistent user memories saved yet."
        return memories.joinToString("\n") { m ->
            "- [id=${m.id}] (${m.category}) ${m.title}: ${m.content}"
        }
    }

    // --- Tasks, Notes, Reminders ---
    suspend fun getAllTasks(): List<TaskEntity> = taskDao.getAll()

    suspend fun getTasksByKind(kind: String): List<TaskEntity> = taskDao.getByKind(kind)

    suspend fun addTask(kind: String, title: String, details: String = "", dueAtMillis: Long? = null): TaskEntity {
        val entity = TaskEntity(kind = kind, title = title.trim(), details = details.trim(), dueAtMillis = dueAtMillis)
        val id = taskDao.insert(entity)
        return entity.copy(id = id)
    }

    suspend fun setTaskCompleted(id: Long, completed: Boolean): Boolean =
        taskDao.setCompleted(id, completed) > 0

    suspend fun deleteTask(id: Long): Boolean = taskDao.deleteById(id) > 0

    // --- Conversation History ---
    suspend fun getRecentConversation(limit: Int = 16): List<ConversationMessageEntity> =
        conversationDao.getRecent(limit)

    suspend fun appendConversation(role: String, content: String) {
        if (content.isBlank()) return
        conversationDao.insert(ConversationMessageEntity(role = role, content = content))
        conversationDao.pruneOld(MAX_CONVERSATION_ROWS)
    }

    suspend fun clearConversation() = conversationDao.clearAll()

    suspend fun exportMemoriesJson(): String {
        val arr = JSONArray()
        for (m in getAllMemories()) {
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("category", m.category)
                put("title", m.title)
                put("content", m.content)
                put("updatedAt", m.updatedAt)
            })
        }
        return arr.toString()
    }

    suspend fun exportTasksJson(): String {
        val arr = JSONArray()
        for (t in getAllTasks()) {
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("kind", t.kind)
                put("title", t.title)
                put("details", t.details)
                put("dueAtMillis", t.dueAtMillis ?: JSONObject.NULL)
                put("completed", t.completed)
            })
        }
        return arr.toString()
    }

    companion object {
        private const val MAX_CONVERSATION_ROWS = 60
    }
}
