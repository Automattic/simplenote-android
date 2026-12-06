package com.automattic.simplenote.models

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTest {

    @Test
    fun `hasSentEmail returns true when email matches sent_to ignoring case`() {
        val properties = JSONObject().put("sent_to", "USER@example.com")
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, properties)

        assertTrue(account.hasSentEmail("user@example.com"))
    }

    @Test
    fun `hasSentEmail returns false when email does not match sent_to`() {
        val properties = JSONObject().put("sent_to", "other@example.com")
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, properties)

        assertFalse(account.hasSentEmail("user@example.com"))
    }

    @Test
    fun `hasSentEmail returns false when sent_to is non-string type`() {
        val properties = JSONObject().put("sent_to", true)
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, properties)

        assertFalse(account.hasSentEmail("user@example.com"))
    }

    @Test
    fun `hasVerifiedEmail returns true when token contains matching username ignoring case`() {
        val tokenJson = JSONObject().put("username", "USER@example.com").toString()
        val properties = JSONObject().put("token", tokenJson)
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, properties)

        assertTrue(account.hasVerifiedEmail("user@example.com"))
    }

    @Test
    fun `hasVerifiedEmail returns false when token is missing`() {
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, JSONObject())

        assertFalse(account.hasVerifiedEmail("user@example.com"))
    }

    @Test
    fun `hasVerifiedEmail returns false when token is invalid json`() {
        val properties = JSONObject().put("token", "invalid-json")
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, properties)

        assertFalse(account.hasVerifiedEmail("user@example.com"))
    }

    @Test
    fun `hasVerifiedEmail returns false when token is non-string type`() {
        val properties = JSONObject().put("token", 7)
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, properties)

        assertFalse(account.hasVerifiedEmail("user@example.com"))
    }

    @Test
    fun `hasVerifiedEmail returns false when username in token does not match`() {
        val tokenJson = JSONObject().put("username", "other@example.com").toString()
        val properties = JSONObject().put("token", tokenJson)
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, properties)

        assertFalse(account.hasVerifiedEmail("user@example.com"))
    }

    @Test
    fun `hasVerifiedEmail returns false when username in token is non-string type`() {
        val tokenJson = JSONObject().put("username", 7).toString()
        val properties = JSONObject().put("token", tokenJson)
        val account = Account.Schema().build(Account.KEY_EMAIL_VERIFICATION, properties)

        assertFalse(account.hasVerifiedEmail("user@example.com"))
    }

    @Test
    fun `schema properties and object contract`() {
        val schema = Account.Schema()
        assertEquals("account", schema.remoteName)

        val initialProps = JSONObject().put("sent_to", "test@example.com")
        val account = schema.build(Account.KEY_EMAIL_VERIFICATION, initialProps)

        assertEquals(Account.KEY_EMAIL_VERIFICATION, account.simperiumKey)
        assertTrue(account.hasSentEmail("test@example.com"))

        val updatedProps = JSONObject().put("sent_to", "updated@example.com")
        schema.update(account, updatedProps)

        assertTrue(account.hasSentEmail("updated@example.com"))
    }
}
