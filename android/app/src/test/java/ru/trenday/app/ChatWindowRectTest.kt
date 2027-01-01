package ru.trenday.app

import org.junit.Assert.*
import org.junit.Test

class ChatWindowRectTest {
    @Test fun exactSourceAndDestinationInBothDirections(){
        val rect=ChatWindowRect(24f,650f,76f,702f)
        assertTrue(rect.isInside(400,800))
        assertEquals(rect,rect.expanded(400,800,0f))
        assertEquals(ChatWindowRect(0f,0f,400f,800f),rect.expanded(400,800,1f))
        assertEquals(ChatWindowRect(12f,325f,238f,751f),rect.expanded(400,800,.5f))
        assertEquals(rect,rect.expanded(400,800,-1f))
        assertEquals(ChatWindowRect(0f,0f,400f,800f),rect.expanded(400,800,2f))
        assertFalse(rect.isInside(400,600))
        assertFalse(ChatWindowRect(0f,0f,0f,0f).isInside(400,800))
    }
    @Test fun rightHandRequestsAnchorIsIndependentOfChat(){
        val chat=ChatWindowRect(24f,650f,76f,702f)
        val requests=ChatWindowRect(324f,650f,376f,702f)
        assertTrue(requests.isInside(400,800))
        assertEquals(requests,requests.expanded(400,800,0f))
        assertEquals(ChatWindowRect(162f,325f,388f,751f),requests.expanded(400,800,.5f))
        assertEquals(chat.expanded(400,800,1f),requests.expanded(400,800,1f))
        assertNotEquals(chat,requests)
    }
}
