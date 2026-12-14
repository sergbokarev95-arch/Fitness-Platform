package ru.trenday.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeApiTest {
    @Test fun tokenFormat(){
        assertTrue(NativeApi.validToken("a".repeat(43)))
        assertFalse(NativeApi.validToken("a".repeat(42)))
        assertFalse(NativeApi.validToken("a".repeat(42)+"\n"))
    }
    @Test fun parsesServerOwnedRoles(){
        val account=NativeApi.parseAccount(JSONObject("""{
          "account":{"id":"11111111-1111-1111-1111-111111111111","name":"Synthetic","email":"a@example.test","canCreateGroup":false},
          "groups":[{"id":"22222222-2222-2222-2222-222222222222","name":"Test","role":"client"}]
        }"""))
        assertEquals("client",account.groups.single().role)
        assertFalse(account.canCreateGroup)
    }
    @Test fun createPermissionComesFromServer(){
        val account=NativeApi.parseAccount(JSONObject("""{
          "account":{"id":"11111111-1111-1111-1111-111111111111","name":"Synthetic","email":"a@example.test","canCreateGroup":true},
          "groups":[]
        }"""))
        assertTrue(account.canCreateGroup)
        assertTrue(account.groups.isEmpty())
    }
    @Test(expected=IllegalStateException::class) fun rejectsUnknownRole(){
        NativeApi.parseAccount(JSONObject("""{
          "account":{"id":"11111111-1111-1111-1111-111111111111","name":"Synthetic","email":"a@example.test","canCreateGroup":false},
          "groups":[{"id":"22222222-2222-2222-2222-222222222222","name":"Test","role":"owner"}]
        }"""))
    }
}
