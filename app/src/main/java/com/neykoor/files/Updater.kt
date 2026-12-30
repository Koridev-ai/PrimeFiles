package com.neykoor.files

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Release(val version: String, val page: String)

object Updater {

    fun latest(repository: String): Release {
        val connection = URL("https://api.github.com/repos/$repository/releases/latest")
            .openConnection() as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 10000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            check(connection.responseCode == 200) { "GitHub respondió ${connection.responseCode}" }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            return Release(json.getString("tag_name").removePrefix("v"), json.getString("html_url"))
        } finally {
            connection.disconnect()
        }
    }

    fun isNewer(candidate: String, current: String): Boolean {
        val left = candidate.split('.').map { it.toIntOrNull() ?: 0 }
        val right = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (index in 0 until maxOf(left.size, right.size)) {
            val difference = left.getOrElse(index) { 0 } - right.getOrElse(index) { 0 }
            if (difference != 0) return difference > 0
        }
        return false
    }
}
