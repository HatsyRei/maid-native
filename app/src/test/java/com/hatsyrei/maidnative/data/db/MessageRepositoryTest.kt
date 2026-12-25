package com.hatsyrei.maidnative.data.db

import com.hatsyrei.maidnative.domain.ChatList
import com.hatsyrei.maidnative.domain.tree.Mappings
import com.hatsyrei.maidnative.domain.tree.MessageTree
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MessageRepositoryTest {

    /** Keeps a row's place on update and puts a new one last, as `rowid` does. */
    private class FakeDao : MessageDao {
        val rows = LinkedHashMap<String, MessageEntity>()
        val written = ArrayList<String>()

        override suspend fun getAll() = rows.values.toList()

        override suspend fun upsert(rows: List<MessageEntity>) = rows.forEach {
            written += it.id
            this.rows[it.id] = it
        }

        override suspend fun deleteByIds(ids: List<String>) = ids.forEach { rows.remove(it) }
    }

    private val dao = FakeDao()
    private val repo = MessageRepository(dao)

    private val chats: Mappings = listOf("a", "b", "c").fold(LinkedHashMap()) { m: Mappings, id ->
        MessageTree.addNode(MessageTree.addNode(m, id, "system", "sys"), "$id+", "user", "hi", id, id)
    }

    private fun assertStored(m: Mappings) = runBlocking {
        dao.written.clear()
        repo.save(m)
        assertEquals(m.keys.toList(), dao.rows.keys.toList())
        assertEquals(m.entries.toList(), MessageRepository(dao).load().entries.toList())
    }

    @Test
    fun save_keepsTheOrderOfMovedRows() = runBlocking {
        assertStored(chats)

        var m = ChatList.setPinned(chats, "a", true)
        assertStored(m)
        assertEquals(listOf("a"), dao.written)
        assertFalse(repo.save(m))

        // Saves are conflated, so one can hold several changes.
        m = MessageTree.addNode(m, "b++", "assistant", "hi", "b", "b+")
        m = ChatList.setPinned(m, "a", false)
        m = ChatList.setPinned(m, "c", true)
        m = MessageTree.deleteNode(m, "b+")
        m = MessageTree.addNode(m, "d", "system", "sys")
        assertStored(m)
    }

    @Test
    fun save_movesTheLastRowBehindOneAddedMeanwhile() {
        val m = MessageTree.addNode(chats, "d", "system", "sys")
        assertStored(m)
        assertStored(ChatList.setPinned(MessageTree.addNode(m, "a++", "assistant", "hi", "a", "a+"), "d", true))
    }
}
