package com.automattic.simplenote.models

import com.simperium.client.BucketObject
import com.simperium.client.BucketSchema
import org.json.JSONException
import org.json.JSONObject

class Account private constructor(key: String, properties: JSONObject) : BucketObject(key, properties) {

    fun hasSentEmail(email: String): Boolean {
        return email.equals(getProperty(FIELD_EMAIL_VERIFICATION_SENT_TO) as String, ignoreCase = true)
    }

    fun hasVerifiedEmail(email: String): Boolean {
        val token = getProperty(FIELD_EMAIL_VERIFICATION_TOKEN) ?: return false

        return try {
            val json = JSONObject(token as String)
            val username = json.opt(FIELD_EMAIL_VERIFICATION_USERNAME)
            email.equals(username as String, ignoreCase = true)
        } catch (exception: JSONException) {
            false
        }
    }

    class Schema : BucketSchema<Account>() {
        init {
            autoIndex()
        }

        override fun build(key: String, properties: JSONObject): Account {
            return Account(key, properties)
        }

        override fun getRemoteName(): String {
            return BUCKET_NAME
        }

        override fun update(account: Account, properties: JSONObject) {
            account.properties = properties
        }
    }

    companion object {
        const val KEY_EMAIL_VERIFICATION = "email-verification"

        private const val BUCKET_NAME = "account"
        private const val FIELD_EMAIL_VERIFICATION_SENT_TO = "sent_to"
        private const val FIELD_EMAIL_VERIFICATION_TOKEN = "token"
        private const val FIELD_EMAIL_VERIFICATION_USERNAME = "username"
    }
}
