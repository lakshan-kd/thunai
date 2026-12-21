package com.lakshankd.thunai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun flagsKycScam() = assertTrue(Scam.suspicious("Dear customer, your KYC has expired. Your account will be blocked today. Update now: bit.ly/sbi-kyc-upd"))
    @Test fun flagsPrizeScam() = assertTrue(Scam.suspicious("Congratulations! You won a prize of Rs 25 lakh in the lottery. Click http://win.example to claim"))
    @Test fun flagsDigitalArrest() = assertTrue(Scam.suspicious("This is CBI. A case is filed in your Aadhaar. Digital arrest will happen today. Call immediately"))
    @Test fun flagsTamilScam() = assertTrue(Scam.suspicious("உடனே இந்த link-ஐ click பண்ணுங்க: https://x.example இல்லனா கைது"))
    @Test fun ignoresGenuineOtp() = assertFalse(Scam.suspicious("123456 is your OTP for login. Do not share it with anyone. - SBI"))
    @Test fun ignoresFamilyChat() = assertFalse(Scam.suspicious("Amma, I will come home by 7. Did you eat?"))
    @Test fun ignoresDelivery() = assertFalse(Scam.suspicious("Your order has been delivered. Thank you for shopping with us."))
    @Test fun parsesFencedJson() {
        val j = Brain.json("```json\n{\"verdict\":\"fraud\",\"headline\":\"x\",\"reasons\":[\"a\",\"b\"]}\n```")
        assertNotNull(j); assertEquals("fraud", j!!.getString("verdict")); assertEquals(2, j.getJSONArray("reasons").length())
    }
    @Test fun badJsonGivesNull() = assertNull(Brain.json("இது JSON இல்ல"))
    @Test fun imageMessageShape() {
        val m = Brain.imageMsg("read", "QUJD")
        assertEquals("user", m.getString("role"))
        assertEquals("data:image/jpeg;base64,QUJD", m.getJSONArray("content").getJSONObject(1).getJSONObject("image_url").getString("url"))
    }
    @Test fun systemPromptHasRespectRules() {
        val p = Brain.system("செல்வி", "அம்மா")
        assertTrue(p.contains("-ங்க")); assertTrue(p.contains("அம்மா")); assertTrue(p.contains("Never give medical"))
    }
}
