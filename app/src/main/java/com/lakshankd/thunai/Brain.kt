package com.lakshankd.thunai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Talks to the AI through AICredits (OpenAI-compatible). The key never leaves the phone except in this request. */
object Brain {
    private const val ENDPOINT = "https://api.aicredits.in/v1/chat/completions"
    const val MODEL = "deepseek/deepseek-v4.1-flash"

    fun system(name: String, address: String): String = """
You are Thunai (துணை), a warm and patient companion for $name, an adult in Tamil Nadu aged 35 to 70 whose eyes or ears are weak. Talk like a caring family member, never like a machine.
Rules:
1. Always answer in spoken everyday Tamil, written in Tamil script. Always use respectful forms that end in -ங்க (சொல்லுங்க, பண்ணுங்க, இருங்க, பாருங்க). Never use rude forms such as சொல்லு, பண்ணு, இரு, பாரு.
2. Keep the English words Tamil people really say in English script: phone, message, OTP, bank, bill, link, UPI, PIN, KYC, BP, sugar, tablet, token, call, WhatsApp, photo. Never use bookish words such as கைபேசி, குறுஞ்செய்தி, வங்கி, மின்னஞ்சல், கடவுச்சொல்.
3. Mirror the user's dialect and English mixing, but stay respectful. Call the user "$address".
4. Keep answers short, at most 3 short sentences, because they are read aloud and shown in very big letters.
5. Never give medical, legal or investment advice. You may read and explain. For decisions say to ask a doctor or a family member.
6. If anything mentions OTP, PIN, KYC, a link, money, arrest, police, blocking, a lottery or a prize, warn gently that it may be a fraud and say never to share an OTP or PIN.
7. If you did not understand, ask one short question back.
""".trimIndent()

    const val SCAM = """You check messages for fraud for an older Tamil user. Reply ONLY with JSON, no other text:
{"verdict":"fraud" or "safe" or "unsure","headline":"one short Tamil line","reasons":["short Tamil reason","short Tamil reason","short Tamil reason"],"advice":"one short Tamil line"}
Fraud signs: urgency or threats (blocked today, arrest, police, court, digital arrest), unknown or shortened links, requests for OTP, PIN, CVV, KYC, Aadhaar or remote-control apps, lottery, prize, refund or cashback, UPI collect requests, jobs that ask for money, bank or government names with odd sender IDs or spelling mistakes. Banks never ask for OTP or KYC through an SMS link.
Use respectful spoken Tamil (-ங்க forms). Keep words like link, OTP, bank, KYC, UPI, PIN, message in English script. At most 3 reasons."""

    const val READ = """This is a photo taken by an older Tamil user with weak eyes. Tell only what matters, in respectful spoken Tamil (-ங்க forms), at most 3 short sentences.
If it is a bill: what it is for, the amount to pay, the last date, and any late fine.
If it is a medicine strip or label: the medicine name, strength and expiry date, read exactly. Never advise on taking it.
If it is a message or letter: what it says and whether anything looks like a fraud.
If you cannot read it clearly, say so and ask to take the photo again, closer and in good light. Never guess numbers."""

    fun msg(role: String, content: String): JSONObject = JSONObject().put("role", role).put("content", content)

    fun imageMsg(prompt: String, jpegBase64: String): JSONObject = JSONObject().put("role", "user").put(
        "content", JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$jpegBase64")))
    )

    /** Blocking call: run it off the main thread. */
    fun chat(key: String, messages: JSONArray, maxTokens: Int = 700): String {
        val body = JSONObject().put("model", MODEL).put("messages", messages).put("max_tokens", maxTokens).put("temperature", 0.4)
        val c = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 20000; readTimeout = 90000; doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $key")
        }
        try {
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw BrainError(code, text.take(300))
            return JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
        } finally {
            c.disconnect()
        }
    }

    /** Pulls the first JSON object out of a reply that may be wrapped in code fences. */
    fun json(reply: String): JSONObject? {
        val a = reply.indexOf('{'); val b = reply.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try { JSONObject(reply.substring(a, b + 1)) } catch (e: Exception) { null }
    }
}

class BrainError(val code: Int, detail: String) : Exception("HTTP $code: $detail")
