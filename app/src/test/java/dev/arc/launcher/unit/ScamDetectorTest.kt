package dev.arc.launcher.unit

import dev.arc.launcher.data.guard.ScamDetector
import dev.arc.launcher.data.guard.ScamLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** On-device scam scoring: real scam shapes (English, Arabic, Urdu, UAE brands) flagged; everyday and genuine bank messages not. */
class ScamDetectorTest {
    private fun scam(text: String, title: String = "") {
        val v = ScamDetector.analyze(text, title)
        assertTrue("expected scam (score ${v.score}, ${v.reasons}): $text", v.isScam)
        assertTrue("reasons should explain it", v.reasons.isNotEmpty())
    }

    private fun clean(text: String, title: String = "") {
        val v = ScamDetector.analyze(text, title)
        assertFalse("expected not a scam (score ${v.score}, ${v.reasons}): $text", v.isScam)
    }

    // ---- true positives

    @Test fun fakeBankWithLookalikeLink() = scam("Emirates NBD: Your account has been suspended. Verify now at http://emiratesnbd-secure.top/login within 24 hours")

    @Test fun parcelCustomsFeeWithShortener() = scam("Emirates Post: Your parcel is on hold due to unpaid customs fee of AED 12.50. Pay here: https://bit.ly/3xYzQ")

    @Test fun rtaFineOnForeignDomain() = scam("RTA: You have an unpaid traffic fine. Pay immediately to avoid penalty: rta-ae.pay-fines.xyz/pay")

    @Test fun otpRequestWithoutLink() = scam("Hi, this is Etisalat support. We sent you a 6-digit code by mistake, please send the code back to us to verify your account.")

    @Test fun prizeWithIpLink() = scam("Congratulations! You have won AED 100,000 in the du anniversary draw. Claim your prize: http://192.168.4.20/claim")

    @Test fun punycodeApple() = scam("Your Apple ID has been locked. Unlock it now at https://xn--pple-43d.com/verify")

    @Test fun aramexDeliveryFailed() = scam("Aramex: delivery failed, address incomplete. Update and pay AED 5 redelivery fee: https://aramex-ae.cfd/track")

    @Test fun policeFineGenericSite() = scam("Dubai Police: you have an outstanding violation. Pay the fine within 24 hours at https://dubai-police-fines.com")

    @Test fun arabicFabAccountSuspended() =
        scam("عميلنا العزيز، تم تعليق حسابك في بنك أبوظبي الأول. يرجى تحديث بياناتك فورا عبر الرابط: http://fab-update.icu")

    @Test fun arabicAramexCustoms() = scam("أرامكس: شحنتك معلقة بسبب رسوم جمركية غير مدفوعة. ادفع 9 دراهم الآن: https://aramex-ae.cfd/pay")

    @Test fun arabicOtpRequest() = scam("مرحبا، أنا من خدمة عملاء اتصالات. أرسل الرمز الذي وصلك الآن لتفعيل حسابك")

    @Test fun urduPrize() = scam("مبارک ہو! آپ نے 50,000 روپے کا انعام جیتا ہے۔ انعام حاصل کرنے کے لیے فوری طور پر اس لنک پر کلک کریں bit.ly/abc123")

    @Test fun urduCodeRequest() = scam("جاز کیش: آپ کا اکاؤنٹ بند ہو جائے گا۔ فوری طور پر اپنا کوڈ بتائیں")

    @Test fun mismatchedBrandSubdomainTrick() = scam("ADCB: unusual login detected, confirm your details: https://adcb.com.secure-login.help/auth")

    // ---- true negatives

    @Test fun genuineOtpSaysDoNotShare() = clean("Your OTP for Emirates NBD transaction is 482910. Do not share this code with anyone.")

    @Test fun genuineArabicOtp() = clean("رمز التحقق الخاص بك هو 482910. لا تشارك هذا الرمز مع أي شخص.")

    @Test fun genuineCardSpend() = clean("ADCB: AED 250.00 spent on your card ending 1234 at CARREFOUR. Not you? Call 600502030")

    @Test fun genuineAramexTracking() = clean("Your Aramex shipment 4412 is out for delivery today. Track it: https://www.aramex.com/track/4412")

    @Test fun genuineDuBill() = clean("du: Your bill of AED 199 is due on 5 Jan. Pay easily at https://www.du.ae/pay")

    @Test fun genuineFabOnRealDomain() = clean("FAB: Your statement for November is ready. View it at https://www.bankfab.com/statements")

    @Test fun genuineRtaSalik() = clean("RTA: Your Salik balance is AED 20. Top up at https://www.salik.ae")

    @Test fun weWillSendYouACode() = clean("We will send you a verification code to log in. It expires in 5 minutes.")

    @Test fun everydayChat() = clean("Hey, are we still on for dinner tonight? I'll bring the cake")

    @Test fun everydayArabic() = clean("مرحبا، كيف حالك؟ نلتقي غدا في المقهى الساعة الخامسة")

    @Test fun everydayUrdu() = clean("بھائی کل شام کو گھر آ جانا، امی نے بلایا ہے")

    @Test fun meetingLink() = clean("Standup moved to 10:30, link: https://meet.google.com/abc-defg-hij", "Sarah")

    @Test fun emptyIsLow() = assertEquals(ScamLevel.LOW, ScamDetector.analyze("").level)

    // ---- links

    @Test fun realBankDomainsAreSafe() {
        listOf(
            "https://www.emiratesnbd.com/en", "https://adcb.com", "https://www.bankfab.com", "https://www.du.ae/personal",
            "https://www.etisalat.ae", "https://www.emiratespost.ae/track", "https://www.aramex.com", "https://www.rta.ae",
            "https://www.dubaipolice.gov.ae", "https://es.adpolice.gov.ae", "https://www.amazon.ae/dp/B0", "https://paypal.com/signin",
            "https://en.wikipedia.org/wiki/Dubai",
        ).forEach { u -> assertFalse("$u should be safe: ${ScamDetector.checkUrl(u).reasons}", ScamDetector.checkUrl(u).suspicious) }
    }

    @Test fun lookalikesAreSuspicious() {
        mapOf(
            "http://emiratesnbd-secure.top/login" to "Emirates NBD",
            "https://emiratesnbd.com.verify-account.xyz" to "Emirates NBD",
            "https://paypa1.com/login" to "PayPal",
            "https://aramex-delivery.info/track" to "Aramex",
            "https://etisalat-rewards.net" to "Etisalat",
        ).forEach { (u, brand) ->
            val v = ScamDetector.checkUrl(u)
            assertTrue("$u should be suspicious", v.suspicious)
            assertTrue("$u should name $brand: ${v.reasons}", v.reasons.any { brand in it })
            assertTrue(v.warning!!.startsWith("Careful"))
        }
    }

    @Test fun disguisedLinks() {
        assertTrue(ScamDetector.checkUrl("https://xn--pple-43d.com").reasons.any { "look-alike" in it })
        assertTrue(ScamDetector.checkUrl("https://аdcb.com/login").suspicious) // Cyrillic а
        assertTrue(ScamDetector.checkUrl("http://192.168.4.20/claim").reasons.any { "number address" in it })
        assertTrue(ScamDetector.checkUrl("https://bit.ly/3xYz").reasons.any { "short link" in it })
        assertTrue(ScamDetector.checkUrl("https://www.emiratesnbd.com@evil.top/").suspicious)
        assertTrue(ScamDetector.checkUrl("javascript:alert(1)").suspicious)
        assertTrue(ScamDetector.checkUrl("https://cheap-deals.top").suspicious)
    }

    @Test fun hostAndDomainHelpers() {
        assertEquals("emiratesnbd.com", ScamDetector.hostOf("https://user@EmiratesNBD.com:443/x?y"))
        assertEquals(listOf("https://bit.ly/abc", "rta-ae.pay-fines.xyz/pay"), ScamDetector.extractUrls("go https://bit.ly/abc, or rta-ae.pay-fines.xyz/pay."))
        assertTrue(ScamDetector.extractUrls("Meet at 10.30, e.g. Mr.Smith's office. AED 12.50").isEmpty())
    }
}
