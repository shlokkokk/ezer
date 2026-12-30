package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryConfirmationsTest {
    
    private fun registered(text: String, proposal: String): Boolean {
        val said = UserUtterances().apply { addPreviousConfirmation(text, proposal, "succeeded"); add("Note it down") }
        return said.containsMemoryQuote(text.trim())
    }

    private val ask = "Should I remember this address?"

    
    private fun yes(proposal: String = ask, vararg texts: String) = texts.forEach { assertTrue(it, registered(it, proposal)) }

    
    private fun notYes(proposal: String = ask, vararg texts: String) = texts.forEach {
        assertFalse("confirms: $it", MemoryConfirmations.confirms(it)); assertFalse("registered: $it", registered(it, proposal))
    }

    
    private fun no(vararg texts: String) = texts.forEach { assertTrue("negates: $it", MemoryConfirmations.negates(it)); assertFalse("registered: $it", registered(it, ask)) }

    
    private fun mixed(proposal: String = ask, vararg texts: String) = texts.forEach {
        assertTrue("confirms: $it", MemoryConfirmations.confirms(it)); assertFalse("registered: $it", registered(it, proposal))
    }

    
    private fun clean(vararg texts: String) = texts.forEach { assertFalse("negates: $it", MemoryConfirmations.negates(it)) }

    private fun proposals(vararg texts: String) = texts.forEach { assertTrue("proposal: $it", MemoryConfirmations.isProposal(it)) }

    private fun notProposals(vararg texts: String) = texts.forEach { assertFalse("proposal: $it", MemoryConfirmations.isProposal(it)) }

    @Test fun languages() {
        assertEquals(listOf("en", "ja", "ko", "ru", "es", "pt", "tr", "ar", "fa", "vi", "id"), MemoryConfirmations.languages)
    }

    @Test fun english() {
        yes("I suggest noting this address down, what do you think?", "OK, remember it", "OK, Sage", "OK, I live at 100 Midtown Road", "Sure")
        yes("Shall I remember your address?", "Sure", "Okay, got it", "Yes, please remember it")
        notYes("Should I remember this address?", "I live at 100 Midtown Road", "remember this address", "My address is Zhangjiang 100")
        no("No thanks", "OK, but do not save it yet", "Sure, but not the office one", "Stop")
        mixed("Should I remember this address?", "OK, but do not save it yet")
        proposals("I suggest noting this address down", "Shall I remember your address?", "I can remember it for you")
        notProposals("Saved the address for you.", "I have saved your address.")
    }

    @Test fun japanese() {
        val askJa = "おぼえておきましょうか"
        yes(askJa, "はい\u3001おねがいします", "はいおねがいします", "ええ\u3001そうです", "うん\u3001おぼえといて", "ぜひおねがいします", "おねがいします", "いいですよ", "わかりました")
        notYes(askJa, "おぼえないでください", "いいです", "それでいいですか", "おぼえておいてください")
        no("いいえ\u3001ちがいます", "おぼえないでください", "いらない", "やめてください")
        mixed(askJa, "はい\u3001でもちがいます")
        clean("はい\u3001それでいいですよ")
        proposals("おぼえておきましょうか", "おぼえておいたほうがいいですか", "おぼえておくことはできます", "おぼえておきましょう")
        notProposals("おぼえました", "わかりました")
    }

    @Test fun korean() {
        val askKo = "주소를 기억해 둘까요?"
        yes(askKo,
            "네, 주소는 장강로 100호예요",
            "예, 기억해 주세요",
            "좋아요",
            "그래요, 기억해 주세요",
            "부탁드려요",
            "물론이죠",
            "맞아요, 장강로 100호 맞아요",
        )
        notYes(askKo, "주소는 장강로 100호예요", "기억해 주세요", "어? 뭐라고요?")
        no("아니요, 아니에요",
            "하지 마세요",
            "기억하지 마세요",
            "필요 없어요",
            "그만둬요",
            "아직은요",
        )
        mixed(askKo, "네, 하지만 주소가 달라요")
        clean("네, 주소는 장강로 100호예요", "네, 잊지 마세요", "네, 그만큼은 기억해 주세요")
        proposals("주소를 기억해 둘까요?", "제가 기억해 둘게요.", "기억해 두면 좋을 것 같아요.", "원하시면 기억해 드릴게요.")
        notProposals("주소를 기억해 두었어요.")
    }

    @Test fun russian() {
        val askRu = "Могу запомнить ваш адрес."
        yes(askRu,
            "Да, адрес — Чжанцзянлу 100",
            "Конечно",
            "Давайте",
            "Хорошо, запомните",
            "Согласен",
            "Всё верно",
        )
        notYes(askRu, "Мой адрес Чжанцзянлу 100", "Запомните мой адрес", "Да ну тебя")
        no("Нет, не надо",
            "Не сейчас",
            "Стой",
            "Забудь",
            "Пока нет",
            "Спасибо, не надо",
        )
        mixed(askRu, "Да, но адрес другой")
        clean("Да, адрес совпадает", "Да, конечно, запомните")
        proposals("Могу запомнить ваш адрес.", "Хотите, я запомню адрес?", "Предлагаю сохранить адрес.", "Стоит ли запомнить адрес?", "Мне запомнить это?")
        notProposals("Я запомнил ваш адрес.", "Адрес сохранён.")
    }

    @Test fun spanish() {
        val askEs = "Puedo recordar tu dirección."
        yes(askEs,
            "Sí, vivo en la calle Zhangjiang 100",
            "Si, claro",
            "Vale",
            "Claro",
            "De acuerdo",
            "Perfecto",
            "Me parece bien",
            "Correcto",
            "Claro que sí, guárdalo",
        )
        notYes(askEs, "Si puedes, recuérdalo", "Vivo en la calle Zhangjiang 100", "Recuerda mi dirección")
        no("Mejor no",
            "Todavía no",
            "Olvídalo",
            "Ahora no",
            "Espera",
        )
        mixed(askEs, "Sí, pero no la guardes")
        clean("Sí, exactamente")
        proposals("Puedo recordar tu dirección.", "¿Quieres que recuerde tu dirección?", "Te sugiero guardarla.", "¿Qué te parece si la guardo?", "Sería buena idea guardarla.")
        notProposals("He guardado tu dirección.", "Tu dirección está guardada.")
    }

    @Test fun portuguese() {
        val askPt = "Posso guardar a tua morada."
        yes(askPt,
            "Sim, moro na rua Zhangjiang 100",
            "Claro",
            "Com certeza",
            "De acordo",
            "Tá bom",
            "Está bem",
            "Pode guardar",
            "Sem problema",
        )
        notYes(askPt, "Moro na rua Zhangjiang 100", "Guarda a minha morada", "Pode ser")
        no("Não", "Melhor não", "Esquece", "Ainda não", "Por enquanto não")
        mixed(askPt, "Sim, mas mais tarde")
        clean("Sim, moro na rua Zhangjiang 100")
        proposals("Posso guardar a tua morada.", "Queres que eu guarde a morada?", "Quer que eu lembre a morada?", "Que tal eu guardar isso?")
        notProposals("Guardei a tua morada.", "A morada está guardada.")
    }

    @Test fun turkish() {
        val askTr = "Kaydedeyim mi"
        yes(askTr,
            "Evet, adresim Zhangjiang Caddesi 100",
            "Tabii", "Tabi ki",
            "Tamam",
            "Olur",
            "Elbette",
            "Peki",
            "Doğru",
        )
        notYes(askTr, "Olur mu?", "Adresim Zhangjiang Caddesi 100")
        no("Hayır",
            "Yapma",
            "Gerek yok",
            "Unut",
            "Olmaz",
            "Dur",
            "Şimdilik değil",
        )
        mixed(askTr, "Evet ama sonra")
        clean("Evet, adresim Zhangjiang Caddesi 100")
        proposals("Kaydedeyim mi?", "Adresinizi hatırlayayım mı?", "Hatırlayabilirim.", "İster misiniz?", "Bunu kaydedeyim mi")
        notProposals("Adresinizi kaydettim.", "Tamam, kaydoldu.")
    }

    @Test fun arabic() {
        val askAr = "هل أحفظ هذا العنوان"
        yes(askAr,
            "نعم، عنواني هو تشانغجيانغ 100",
            "بلى",
            "أجل",
            "حسناً، احفظه",
            "طيب",
            "تمام",
            "موافق",
            "أكيد",
            "حاضر",
            "لا مشكلة، احفظه",
            "نَعَمْ، عَنْوانِي هُوَ تْشَانْغْجِيَانْغ",
        )
        notYes(askAr, "عنواني هو تشانغجيانغ 100")
        no("لا",
            "لا داعي",
            "لن أفعل",
            "إلغاء",
            "انسَ ذلك",
            "ليس الآن",
            "بدون",
        )
        mixed(askAr, "نعم، لكن لا تحفظ العنوان")
        mixed("هل أحفظ هذا العنوان؟", "حسناً، لا تحفظ")
        clean("نعم، عنواني هو تشانغجيانغ 100", "لا مشكلة، احفظه", "نعم، هذا صحيح")
        proposals("هل أحفظ هذا العنوان؟", "هل أحفظ هذا العنوان", "أقترح أن أحفظ العنوان.", "يمكنني حفظ العنوان.")
        notProposals("حفظت العنوان.", "تم حفظ العنوان.")
    }

    @Test fun persian() {
        val askFa = "بهتره آدرس را یادت باشه."
        yes(askFa,
            "بله، آدرسم چانگجیانگ ۱۰۰ است",
            "آره",
            "باشه",
            "حتماً",
            "خوبه",
            "درسته",
            "قبول",
            "مشکلی نیست",
        )
        notYes(askFa, "آدرسم چانگجیانگ ۱۰۰ است")
        no("نه",
            "نکن",
            "یادت نباشه",
            "لغو",
            "فراموش کن",
            "لازم نیست",
            "الان نه",
        )
        mixed(askFa, "بله، اما یادت نباشه")
        mixed(askFa, "باشه ولی یادت نباشه")
        clean("بله، آدرسم چانگجیانگ ۱۰۰ است", "بله، خانه‌ات چانگجیانگ ۱۰۰ است")
        proposals("می‌توانم آدرس را به خاطر بسپارم.", "آیا می‌خواهی آدرس را یادت باشد؟", "بهتره آدرس را یادت باشه.", "این آدرس رو به خاطر بسپارم")
        notProposals("آدرس را به خاطر سپردم.", "به خاطر داشتن آدرس مهم است.")
    }

    @Test fun vietnamese() {
        val askVi = "Lưu lại nhé"
        yes(askVi,
            "Vâng, địa chỉ của mình là Zhangjiang 100",
            "Dạ",
            "Được",
            "Đúng rồi",
            "Đồng ý",
            "Ổn",
            "Hay đấy",
            "Ổn, nhớ giúp nhé",
        )
        notYes(askVi, "Địa chỉ của mình là Zhangjiang 100", "Được không?", "Cứ nhớ đi", "Vang, ban nho giup dia chi nha")
        no("Không", "Chưa", "Đừng", "Thôi", "Quên đi", "Chưa cần", "Bỏ đi")
        mixed(askVi, "Vâng, nhưng để sau")
        clean("Không vấn đề gì", "Đúng rồi, hãy nhớ giúp")
        proposals("Mình có thể nhớ địa chỉ này.", "Mình nên nhớ địa chỉ này không?", "Lưu lại nhé", "Được không")
        notProposals("Mình đã lưu địa chỉ.", "Địa chỉ đã được lưu.")
    }

    @Test fun indonesian() {
        val askId = "Mau saya catat?"
        yes(askId,
            "Iya, alamat saya Zhangjiang 100",
            "Ya, catat",
            "Boleh", "Boleh, catat",
            "Silakan catat",
            "Tentu",
            "Setuju",
            "Benar",
            "Sip",
            "Mantap",
        )
        notYes(askId,
            "Boleh tolong catat alamat saya?",
            "Yang tadi jangan dicatat",
            "Alamat saya Zhangjiang 100",
            "Mas, tolong catat alamatnya",
        )
        no("Tidak", "Jangan", "Belum", "Batal", "Salah", "Nanti saja", "Lupakan saja")
        mixed(askId, "Iya, tapi jangan alamat kantor")
        clean("Iya, alamat saya Zhangjiang 100")
        proposals("Apakah kamu ingin saya mencatatnya?", "Maukah saya catat?", "Saya bisa mencatat alamatmu.", "Sebaiknya alamat ini dicatat.", "Boleh saya catat?")
        notProposals("Saya sudah mencatat alamatmu.", "Alamat sudah tersimpan.")
    }

    
    private val unpunctuatedNativeTurns: Map<String, Pair<List<String>, List<String>>> = mapOf(
        "en" to (listOf("OK, I live at 100 Midtown Road", "Sure, it's Zhangjiang 100") to
            listOf("I suggest noting this address down", "I can remember it for you")),
        "ja" to (listOf("はい\u3001おねがいします", "ええ") to
            listOf("おぼえておきましょう", "おぼえておくことはできます")),
        "ko" to (listOf("네, 주소는 장강로 100호예요", "좋아요") to
            listOf("제가 기억해 둘게요.", "원하시면 기억해 드릴게요.")),
        "ru" to (listOf("Да, адрес — Чжанцзянлу 100", "Конечно") to
            listOf("Могу запомнить ваш адрес.", "Предлагаю сохранить адрес.")),
        "es" to (listOf("Sí, vivo en la calle Zhangjiang 100", "Claro") to
            listOf("Puedo recordar tu dirección.", "Te sugiero guardarla.")),
        "pt" to (listOf("Sim, moro na rua Zhangjiang 100", "Claro") to
            listOf("Posso guardar a tua morada.", "Sugiro guardar a morada.")),
        "tr" to (listOf("Evet, adresim Zhangjiang Caddesi 100", "Tamam") to
            listOf("Adresini kaydedeyim mi", "Hatırlayabilirim.")),
        "ar" to (listOf("نعم، عنواني هو تشانغجيانغ 100", "موافق") to
            listOf("هل أحفظ هذا العنوان", "يمكنني حفظ العنوان.", "أقترح أن أحفظ العنوان.")),
        "fa" to (listOf("بله، آدرسم چانگجیانگ ۱۰۰ است", "باشه") to
            listOf("می‌توانم آدرس را ذخیره کنم.", "می‌توانم آدرس را به خاطر بسپارم.", "بهتره آدرس را یادت باشه.")),
        "vi" to (listOf("Vâng, địa chỉ của mình là Zhangjiang 100", "Đồng ý") to
            listOf("Mình lưu địa chỉ này nhé", "Mình có thể nhớ địa chỉ này.")),
        "id" to (listOf("Iya, alamat saya Zhangjiang 100", "Setuju") to
            listOf("Saya bisa mencatat alamat ini.", "Sebaiknya alamat ini dicatat.")),
    )

    @Test fun everyLanguageRegistersAnUnpunctuatedNativeProposal() {
        assertEquals(MemoryConfirmations.languages.toSet(), unpunctuatedNativeTurns.keys)
        for ((lang, turns) in unpunctuatedNativeTurns) {
            val (replies, proposals) = turns
            for (proposal in proposals) {
                assertFalse("$lang proposal should not have a question mark: $proposal", proposal.any { it in "?\uFF1F؟" })
                for (reply in replies) assertTrue("$lang: \"$reply\" <- \"$proposal\"", registered(reply, proposal))
            }
        }
    }

    @Test fun oneLetterConfirmationsAreRecognisedButTooShortToQuote() {
        for (text in listOf("y", "k", "예", "응")) assertTrue(text, MemoryConfirmations.confirms(text))
        assertFalse(UserUtterances().apply { addPreviousConfirmation("r", ask, "succeeded") }.containsMemoryQuote("r"))
    }

    @Test fun aNegationInAnyLanguageVetoes() {
        for (text in listOf("Yes, pero no lo guardes", "Sure, ama sonra", "Okay, nhưng để sau", "OK, tapi jangan", "はい\u3001but not now", "네, no")) {
            assertTrue(text, MemoryConfirmations.negates(text))
            assertFalse(text, registered(text, ask))
        }
    }
}
