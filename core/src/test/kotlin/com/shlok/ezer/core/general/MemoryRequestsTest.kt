package com.shlok.ezer.core.general

import com.shlok.ezer.core.engine.memory.UserUtterances
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MemoryRequestsTest {
    private class Sample(val text: String, val want: Boolean, val note: String)

    private fun assertRemember(vararg samples: Sample) {
        for (s in samples) {
            val said = UserUtterances().apply { add(s.text) }
            assertEquals(s.note + "\"" + s.text + "\"", s.want,
                said.quotedClauses(s.text).any { clauses -> clauses.any(MemoryRequests::asksToRemember) })
        }
    }

    private fun assertEdit(op: String, vararg samples: Sample) {
        for (s in samples) assertEquals("[$op] " + s.note + "\"" + s.text + "\"", s.want, MemoryRequests.requested(op, s.text, listOf(s.text)))
    }

    @Test fun languages() {
        assertEquals(listOf("en", "ko", "ru", "es", "pt", "tr", "ar", "fa", "ug", "vi", "id"), MemoryRequests.languages)
    }

    @Test fun korean() {
        // ---- 한국어 ----
        assertRemember(
            Sample("이 주소 기억해 줘", true, "remember this address"),
            Sample("제 생일을 기억해 두세요", true, "please remember my birthday"),
            Sample("이거 꼭 기억해놔", true, "make sure to remember this"),
            Sample("저는 고양이 알레르기가 있으니까 잊지 마세요", true, "I am allergic to cats, do not forget"),
            Sample("이 정보는 저장해 둬", true, "save this information"),
            Sample("그건 기억하지 말고, 이것만 기억해", true, "do not remember that, only this"),
            Sample("이거 기억하고 있어 줘", true, "keep this in mind for me for good"),
            Sample("이건 기억하지 마세요", false, "do not remember this"),
            Sample("그 정보는 저장하지 마", false, "do not save that information"),
            Sample("이건 잊어버려", false, "forget this"),
            Sample("기억에서 지워 버려", false, "wipe it from memory"),
            Sample("제 주소 기억나?", false, "do you remember my home address"),
            Sample("어제 뭐 먹었는지 기억해요?", false, "do you still remember what we ate yesterday"),
            Sample("제가 알레르기 있죠, 기억나요?", false, "I have an allergy, remember?"),
            Sample("기억 안 나?", false, "cannot recall it?"),
            Sample("기억력이 어떻게 작동해?", false, "how does memory work"),
            Sample("이건 기억할게요", false, "I will remember this"),
            Sample("이걸 기억해야 해", false, "this must be remembered (no one told who)"),
            Sample("그 얘기 기억하고 있어?", false, "do you still remember that"),
        )
        assertEdit(
            "update",
            Sample("그 기억 좀 수정해 줘", true, "change that memory for me"),
            Sample("주소 기록을 새 주소로 변경해 주세요", true, "please change the address record to the new address"),
            Sample("그 기억을 좀 더 짧게 줄여 줘", true, "make that memory a bit shorter"),
            Sample("옛날 주소 기억을 고쳐 줘", true, "change the old address memory"),
            Sample("그 기억은 바꾸지 마세요", false, "please do not change that memory"),
            Sample("수정 화면은 어디서 열어?", false, "where do I open the edit page"),
            Sample("만약 이사 가면 주소 기억을 바꿔 줘", true, "if I move, change the address memory"),
            Sample("그건 안 바꿔도 돼", false, "no need to change that"),
            Sample("그건안바꿔도 돼", false, "no need to change that (no spaces)"),
        )
        assertEdit(
            "delete",
            Sample("그 기억 삭제해 줘", true, "delete that memory"),
            Sample("옛날 주소 기억은 지워 버려", true, "wipe out the old address memory"),
            Sample("그 기억을 없애 줘", true, "remove that memory"),
            Sample("그건 잊어버려", true, "forget that"),
            Sample("그 기억 좀 삭제", true, "that memory, delete it"),
            Sample("그 기억을 삭제해도 돼?", true, "can that memory be deleted"),
            Sample("그 기억은 삭제하지 마", false, "do not delete that memory"),
            Sample("주소 기억은 지우지 마세요", false, "please do not wipe the address memory"),
            Sample("그대로 남겨 줘", false, "leave it as is"),
            Sample("그냥 냅둬요", false, "just leave it like that"),
            Sample("삭제 버튼이 어디 있어?", false, "where is the delete button"),
            Sample("만약 제가 그 기억을 지우라고 하면 어떻게 할 거야?", false, "if I asked you to delete that memory, what would you do"),
            Sample("그 기억은 안 지워도 돼", false, "no need to delete that memory"),
            Sample("그건안지워도 돼", false, "no need to delete that (no spaces)"),
        )
    }

    @Test fun russian() {
        // ---- Русский ----
        assertRemember(
            Sample("Запомни мой новый адрес: улица Ленина, 5", true, "remember my new address: 5 Lenin Street"),
            Sample("Пожалуйста, запомните, что я вегетарианец", true, "please remember I am vegetarian"),
            Sample("Сохрани это в памяти", true, "save this in memory"),
            Sample("Возьми на заметку: я не пью кофе", true, "note it: I do not drink coffee"),
            Sample("Не забудь, что у меня аллергия на арахис", true, "do not forget I am allergic to peanuts"),
            Sample("Мой номер запиши себе", true, "note down my new number"),
            Sample("Держи в уме, что по пятницам я ухожу рано", true, "remember, I leave early on Friday"),
            Sample("Помни, что я предпочитаю чай", true, "remember I prefer tea"),
            Sample("Не запоминай этот номер", false, "do not remember this number"),
            Sample("Не нужно сохранять это", false, "no need to save this"),
            Sample("Это не надо запоминать", false, "no need to remember this"),
            Sample("Забудь про старый адрес", false, "forget the old address"),
            Sample("Можно не запоминать", false, "you can skip remembering it"),
            Sample("Ты помнишь, какой у меня адрес?", false, "do you remember my address"),
            Sample("Вы помните, что я говорил?", false, "do you (formal) remember what I said"),
            Sample("Я помню, что ты говорил", false, "I remember you said"),
            Sample("Я запомнил этот адрес", false, "I memorized this address"),
            Sample("Я запомню это", false, "I will remember this"),
            Sample("Как работает твоя память?", false, "how does your memory work"),
            Sample("Запиши видео с экрана", false, "record a screen video (here запиши means record)"),
            Sample("Не забудьте, что завтра встреча", true, "do not forget there is a meeting tomorrow"),
            Sample("Забудь, что я говорил про чай", false, "forget what I said about tea"),
            Sample("Запиши мой новый номер", true, "write down my new number"),
            Sample("Запиши разговор", false, "record the call"),
            Sample("Не хочу, чтобы ты запоминал мой адрес", false, "I do not want you to remember my address"),
            Sample("Не надо ничего запоминать", false, "no need to remember anything"),
            Sample("Не забудь запомнить этот адрес", true, "do not forget to remember this address"),
            Sample("Запомни: мне нужно записать сына в школу", true, "remember: I need to enroll my son in school"),
            Sample("Этот адрес не сохраняй", false, "do not save this address"),
        )
        assertEdit(
            "update",
            Sample("Измени запись про адрес: теперь я живу в Казани", true, "change the address record: I live in Kazan now"),
            Sample("Обнови мою запись о дне рождения", true, "update my birthday record"),
            Sample("Сделай эту запись короче", true, "make this record a bit shorter"),
            Sample("Ничего не меняй", false, "do not change anything"),
            Sample("Где журнал изменений?", false, "where is the change log (изменений is the noun change)"),
            Sample("Проверь обновления приложения", false, "check for app updates"),
            Sample("Если перееду, измени запись про адрес", true, "if I move, change the address record"),
            Sample("Не хочу ничего менять", false, "I do not want to change anything"),
            Sample("Помоги мне изменить запись об адресе", true, "change the address record for me"),
            Sample("Запись об адресе пока не меняй", false, "do not change the address record yet"),
        )
        assertEdit(
            "delete",
            Sample("Удали запись про старый адрес", true, "delete the old address record"),
            Sample("Вычеркни старый адрес из памяти", true, "strike the old address from memory"),
            Sample("Забудь мой прежний номер", true, "forget my old number"),
            Sample("Не удаляй запись про адрес", false, "do not delete the address record"),
            Sample("Не забудь мой адрес", false, "do not forget my address"),
            Sample("Оставь всё как есть", false, "keep everything as is"),
            Sample("Не трогай эту запись", false, "do not touch this record"),
            Sample("Где кнопка удаления?", false, "where is the delete button"),
            Sample("Если я попрошу удалить эту запись, что ты сделаешь?", false, "if I asked you to delete this record, what would you do"),
            Sample("Что бы ты сделал, если бы я попросил удалить это?", false, "if I asked you to delete this, what would you do"),
            Sample("Ни в коем случае не удаляй", false, "do not delete it no matter what"),
            Sample("Не надо ничего удалять", false, "no need to delete anything"),
            Sample("Удали, пожалуйста, запись про адрес", true, "please delete the address record"),
            Sample("Не хочу, чтобы ты удалял эту запись", false, "I do not want you to delete this record"),
            Sample("Забудь старую запись", true, "forget the old record"),
            Sample("Я не уверен, но если что — удали запись про старый адрес", true, "not sure, but just in case delete the old address record"),
            Sample("Помоги мне удалить запись о старом адресе", true, "delete the old address record for me"),
            Sample("Мне нужно удалить запись о старом адресе", true, "I want to delete the old address record"),
            Sample("Запись о старом телефоне удали", true, "delete the old phone record"),
            Sample("Запись о машине хочу удалить", true, "I want to delete the car record"),
            Sample("Запись про адрес не удаляй", false, "do not delete the address record"),
            Sample("Мне не нужно удалять эту запись", false, "I do not need to delete this record"),
            Sample("Эту запись я не хочу удалять", false, "I do not want to delete this record"),
        )
    }

    @Test fun spanish() {
        // ---- Español ----
        assertRemember(
            Sample("Recuerda que me mudé a Lima", true, "remember I moved to Lima"),
            Sample("Acuerdate de que no como cilantro", true, "remember I do not eat cilantro (no accent typed)"),
            Sample("Guárdame este dato: trabajo de remoto los viernes", true, "note this down for me: remote work on Friday"),
            Sample("Apunta mi número nuevo", true, "write down my new number"),
            Sample("Memoriza que soy alérgico al cacahuete", true, "remember I am allergic to peanuts"),
            Sample("No olvides que soy vegetariano", true, "do not forget I am vegetarian"),
            Sample("No se te olvide, llego tarde los martes", true, "do not forget, I will be late on Tuesday"),
            Sample("No guardes nada de esta página", false, "do not save anything on this page"),
            Sample("No quiero que apuntes mi teléfono", false, "I do not want you to remember my phone number"),
            Sample("No es necesario que lo memorices", false, "no need to memorize it"),
            Sample("Olvida esa dirección", false, "forget that address"),
            Sample("¿Te acuerdas de la dirección que te di?", false, "do you remember the address I gave you"),
            Sample("¿Recuerdas qué te pedí ayer?", false, "do you remember what I asked you to do yesterday"),
            Sample("¿Cómo funciona tu memoria?", false, "how does your memory work"),
            Sample("El disco duro no tiene memoria suficiente", false, "not enough disk memory"),
            Sample("Play this record and tell me the singer", false, "play this record and tell me who the singer is (English record)"),
            Sample("The guard saved the day", false, "the bodyguard saved the day (English guard)"),
            Sample("No sé, apunta esto", true, "not sure, note this down first"),
            Sample("Recuerda que mi vecino guarda mis llaves", true, "remember the neighbor keeps my keys"),
            Sample("Eso no lo guardes", false, "do not save that"),
            Sample("Recuerda que en Wisconsin guardar el coche en la calle está prohibido", true, "remember: in Wisconsin you cannot park on the street overnight"),
            Sample("Lee esto sin guardar nada", false, "read this, do not save anything"),
        )
        assertEdit(
            "update",
            Sample("Cambia mi dirección en el recuerdo", true, "change the address in memory"),
            Sample("Actualiza el recuerdo de mi teléfono", true, "update my phone number memory"),
            Sample("No cambies nada todavía", false, "do not change anything yet"),
            Sample("Abre los ajustes de la app", false, "open app settings"),
            Sample("Si me mudo, cambia mi dirección en el recuerdo", true, "if I move, change the address in memory"),
            Sample("Actualiza la nota: mi teléfono cambió", true, "update that note: my phone number changed"),
            Sample("Esa nota no la cambies", false, "do not change that note"),
            Sample("Actualiza la nota: Yeltsin cambió de número", true, "update that note: Yeltsin changed his number"),
            Sample("Revisa la nota sin cambiar nada", false, "look at that note, do not change anything"),
        )
        assertEdit(
            "delete",
            Sample("Borra el recuerdo de mi dirección antigua", true, "delete my old address memory"),
            Sample("Elimina ese dato, por favor", true, "please delete that data"),
            Sample("Olvida mi dirección antigua", true, "forget my old address"),
            Sample("No borres el recuerdo de mi dirección", false, "do not delete my address memory"),
            Sample("No quiero que elimines ese dato", false, "I do not want you to delete that data"),
            Sample("No olvides mi dirección del trabajo", false, "do not forget my work address"),
            Sample("Deja eso como está", false, "leave that as is"),
            Sample("Si te pidiera borrar ese recuerdo, ¿qué harías?", false, "if I asked you to delete that memory, what would you do"),
            Sample("Borra el recuerdo del teléfono olvidado en el taxi", true, "delete the memory about leaving my phone in a taxi"),
            Sample("Esa nota no la borres", false, "do not delete that note"),
            Sample("Revisa la nota sin borrar nada", false, "look at that note, do not delete anything"),
        )
    }

    @Test fun portuguese() {
        // ---- Português ----
        assertRemember(
            Sample("Lembra que não como glúten", true, "remember I do not eat gluten"),
            Sample("Lembre-se de que minha filha se chama Ana", true, "remember my daughter is called Ana"),
            Sample("Guarde esta informação para mim", true, "save this information for me"),
            Sample("Salva o meu endereço novo", true, "save my new address"),
            Sample("Anota que chego às dez", true, "note that I arrive at ten"),
            Sample("Não esqueça que tenho reunião amanhã", true, "do not forget I have a meeting tomorrow"),
            Sample("Não se esqueça do meu aniversário", true, "do not forget my birthday"),
            Sample("Não guarde nada disso", false, "do not save any of this"),
            Sample("Não quero que você anote meu telefone", false, "I do not want you to remember my phone number"),
            Sample("Esquece isso", false, "forget this"),
            Sample("Você lembra do meu endereço?", false, "do you remember my address"),
            Sample("Lembra disso?", false, "remember this?"),
            Sample("Deixa um lembrete para mim", false, "leave me a reminder (lembrete means reminder, not remember)"),
            Sample("Como funciona sua memória?", false, "how does your memory work"),
            Sample("Eu lembro que você mora em SP", false, "I remember you live in Sao Paulo"),
            Sample("Não sei, anota isso", true, "I do not know, note this down"),
            Sample("Lembra que o Bruno guarda as chaves do escritório", true, "remember Bruno keeps the office keys"),
            Sample("Isso não precisa guardar", false, "no need to save this"),
            Sample("Anota: talvez eles precisem guardar as caixas na garagem", true, "note: they may have to put the boxes in the garage"),
            Sample("Lê isto sem guardar", false, "read this, no need to save it"),
        )
        assertEdit(
            "update",
            Sample("Muda o endereço na lembrança", true, "change the address in memory"),
            Sample("Atualiza a lembrança do meu telefone", true, "update my phone number memory"),
            Sample("Não muda nada ainda", false, "do not change anything yet"),
            Sample("Atualiza a nota: o plano mudou", true, "update that note: the plan changed"),
            Sample("Essa nota não precisa mudar", false, "no need to change that note"),
            Sample("Atualiza a nota: talvez precisem mudar a data", true, "update that note: they may have to change the date"),
            Sample("Atualiza a nota quando avisem a mudança de horário", true, "update that note once they announce the new time"),
            Sample("Lê a nota sem mudar nada", false, "read that note, do not change anything"),
        )
        assertEdit(
            "delete",
            Sample("Apaga a lembrança do meu endereço antigo", true, "delete my old address memory"),
            Sample("Tira esse dado daí", true, "take that data out"),
            Sample("Esquece o meu endereço antigo", true, "forget my old address"),
            Sample("Não apague essa lembrança", false, "do not delete that memory"),
            Sample("Não esqueça meu endereço do trabalho", false, "do not forget my work address"),
            Sample("Deixa isso como está", false, "leave that as is"),
            Sample("Se eu te pedisse para apagar isso, o que você faria?", false, "if I asked you to delete this, what would you do"),
            Sample("Como você reagiria se eu mandasse apagar isso?", false, "if I told you to delete this, how would you react"),
            Sample("Apaga a nota do plano de limpeza", true, "delete the cleaning plan note"),
            Sample("Essa nota não precisa apagar", false, "no need to delete that note"),
            Sample("Lê a nota sem apagar nada", false, "read that note, do not delete anything"),
        )
    }

    @Test fun turkish() {
        // ---- Türkçe ----
        assertRemember(
            Sample("Bu adresi aklında tut", true, "remember this address"),
            Sample("Benim doğum günümü hatırla", true, "remember my birthday"),
            Sample("Bunu hafızana al", true, "save this in your memory"),
            Sample("Not al: cuma günleri uzaktan çalışıyorum", true, "note it: I work remotely on Friday"),
            Sample("Fıstığa alerjim var, unutma", true, "I am allergic to peanuts, do not forget"),
            Sample("Bunu kaydet", true, "save this"),
            Sample("Hatırlamanı istiyorum: arkadaşımın adı Ayşe", true, "I want you to remember: my friend is called Ayşe"),
            Sample("Bunları not et", true, "note these down"),
            Sample("Bu bilgiyi aklında bulundur", true, "keep this information in mind"),
            Sample("Hatirla, Istanbul'da oturuyorum", true, "remember, I live in Istanbul (ı typed as i)"),
            Sample("Bu bilgiyi hatırlama", false, "do not remember this information"),
            Sample("Bunu kaydetme", false, "do not save this"),
            Sample("Not alma", false, "do not take notes"),
            Sample("Bunu unutabilirsin", false, "you can forget this"),
            Sample("Aklına gelen her şeyi kaydetme", false, "do not save whatever comes to mind"),
            Sample("Dün söylediklerimi hatırlıyor musun?", false, "do you still remember what I said yesterday"),
            Sample("Benim adresimi hatırlar mısın?", false, "do you remember my address"),
            Sample("Hatırladın mı?", false, "did you recall it"),
            Sample("Hafızan nasıl çalışıyor?", false, "how does your memory work"),
            Sample("Kaydetmeni istiyorum: yeni adresim Kadıköy", true, "I want you to save: my new address is in Kadıköy"),
            Sample("Not almanı istiyorum", true, "I want you to take a note"),
            Sample("Bunu hatırlamana gerek yok", false, "no need to remember this"),
        )
        assertEdit(
            "update",
            Sample("Adres bilgimi güncelle", true, "update my address info"),
            Sample("O kaydı düzelt", true, "correct that record"),
            Sample("Kaydı değiştir: yeni numaram 555", true, "change the record: my new number is 555"),
            Sample("O kaydı biraz kısalt", true, "make that record a bit shorter"),
            Sample("Kaydı değiştirme", false, "do not change that record"),
            Sample("Güncelleme ekranını aç", false, "open the update screen"),
            Sample("Aynen kalsın", false, "keep it as is"),
            Sample("Taşınırsam adres kaydını güncelle", true, "if I move, update the address record"),
            Sample("Update etme, sonra bakarız", false, "do not update yet"),
        )
        assertEdit(
            "delete",
            Sample("Eski adres kaydını sil", true, "delete the old address record"),
            Sample("O kaydı kaldır", true, "remove that record"),
            Sample("Numaramı hafızandan çıkar", true, "take my number out of your memory"),
            Sample("Şunu unut", true, "forget that"),
            Sample("Eski kaydı yok et", true, "wipe out the old record"),
            Sample("O kaydı silme", false, "do not delete that record"),
            Sample("Adres kaydımı kaldırma", false, "do not remove my address record"),
            Sample("Olduğu gibi bırak", false, "keep it as is"),
            Sample("Fıstık alerjimi unutma", false, "do not forget my peanut allergy"),
            Sample("Silme butonu nerede?", false, "where is the delete button"),
            Sample("Senden o kaydı silmeni istesem ne yapardın?", false, "if I asked you to delete that record, what would you do"),
            Sample("Sil dersem ne yaparsın?", false, "if I said delete, what would you do"),
            Sample("Delete etme o kaydı", false, "do not delete that record"),
        )
    }

    @Test fun arabic() {
        // ---- العربية ----
        assertRemember(
            Sample("احفظ هذا العنوان", true, "remember this address"),
            Sample("تذكّر أني نباتي", true, "remember I am vegetarian"),
            Sample("احتفظ بهذا الرقم", true, "keep this number saved"),
            Sample("خزّن هذه المعلومات", true, "save this information"),
            Sample("لا تنسَ أن لدي حساسية من الفول السوداني", true, "do not forget I am allergic to peanuts"),
            Sample("وتذكر أن موعد الاجتماع يوم الثلاثاء", true, "and remember the meeting is on Tuesday"),
            Sample("اجعل هذا في ذاكرتك: عمري ثلاثون عاماً", true, "keep this in your memory: I am thirty"),
            Sample("لا تحفظ هذه المعلومة", false, "do not save this information"),
            Sample("انسَ ما قلته عن رقمي القديم", false, "forget the old number I mentioned"),
            Sample("بدون حفظ هذه المعلومات", false, "do not save this information"),
            Sample("هل تتذكر عنواني؟", false, "do you remember my address"),
            Sample("كم تذكرة الطائرة؟", false, "how much is the plane ticket (تذكرة means ticket, same spelling)"),
            Sample("ما هي ذاكرتك؟", false, "what is your memory"),
            Sample("تذكرت أن عندي موعد", false, "I remembered I have an appointment"),
            Sample("لا تحفظ رقمي، واحفظ عنواني", true, "do not save my number, remember my address (the part after the comma is the request)"),
            Sample("هل تتذكر عنواني؟ احفظ رقمي الجديد", true, "do you remember my address? remember my new number"),
        )
        assertEdit(
            "update",
            Sample("عدل عنواني في الذاكرة", true, "change the address in memory"),
            Sample("قم بتحديث الرقم المحفوظ", true, "update the saved number"),
            Sample("أريد تعديل هذه المعلومة", true, "I want to change this information"),
            Sample("صحح اسم الشارع في الذاكرة", true, "correct the street name in memory"),
            Sample("لا تعدل هذه المعلومة", false, "do not change this information"),
            Sample("إذا انتقلت، عدل عنواني في الذاكرة", true, "if I move, change the address in memory"),
        )
        assertEdit(
            "delete",
            Sample("احذف عنواني القديم من الذاكرة", true, "delete my old address from memory"),
            Sample("امسح هذه المعلومة", true, "wipe this information"),
            Sample("انس عنواني القديم", true, "forget my old address"),
            Sample("أزل هذا الرقم من ذاكرتك", true, "take this number out of your memory"),
            Sample("لا تحذف عنواني", false, "do not delete my address"),
            Sample("لا تنسَ عنوان بيتي", false, "do not forget my home address"),
            Sample("اتركه كما هو", false, "just keep it as is"),
            Sample("احتفظ بهذه المعلومة", false, "keep this information saved"),
            Sample("أين زر الحذف؟", false, "where is the delete button"),
            Sample("لو طلبت منك حذف هذا العنوان، ماذا ستفعل؟", false, "if I asked you to delete this address, what would you do"),
            Sample("ماذا لو قلت لك احذف هذه المعلومة، كيف ستتصرف؟", false, "if I told you to delete this information, how would you respond"),
        )
    }

    @Test fun persian() {
        // ---- فارسی ----
        assertRemember(
            Sample("این آدرس رو به خاطر بسپار", true, "memorize this address"),
            Sample("یادت باشه ساعت ۹ صبح جلسه دارم", true, "remember I have a meeting at 9 AM"),
            Sample("من گیاه‌خوارم، فراموش نکن", true, "I am vegetarian, do not forget"),
            Sample("این شماره رو ذخیره کن", true, "save this number"),
            Sample("یادت نره که پنجشنبه‌ها زود می‌رم", true, "do not forget I leave very early on Thursday"),
            Sample("این رو یادداشت کن", true, "note this down"),
            Sample("در حافظه‌ت نگهش دار", true, "keep it safe in your memory"),
            Sample("این اطلاعات رو ذخیره نکن", false, "do not save this information"),
            Sample("یادداشت نکن", false, "do not take records"),
            Sample("فراموش کن چی گفتم", false, "forget what I said"),
            Sample("یادت نباشه", false, "you do not need to remember"),
            Sample("یادته بهت گفتم کجا کار می‌کنم؟", false, "do you remember I told you where I work"),
            Sample("به یاد داری چی گفتم؟", false, "do you remember what I said"),
            Sample("یادت میاد؟", false, "did you recall it"),
            Sample("حافظه گوشی پر شده", false, "phone storage is full"),
        )
        assertEdit(
            "update",
            Sample("این یادداشت رو ویرایش کن", true, "edit this note"),
            Sample("آدرس رو تغییر بده", true, "change the address"),
            Sample("این مورد رو اصلاح کن", true, "modify this item"),
            Sample("متنش رو کوتاه‌تر کن", true, "make its content a bit shorter"),
            Sample("ویرایشش نکن", false, "do not edit it"),
            Sample("دست نزن", false, "do not touch"),
            Sample("دکمه ویرایش کجاست؟", false, "where is the edit button"),
            Sample("اگه اسباب‌کشی کردم، آدرس رو تغییر بده", true, "if I move, change the address"),
        )
        assertEdit(
            "delete",
            Sample("این آدرس رو حذف کن", true, "delete this address"),
            Sample("پاکش کن", true, "delete it"),
            Sample("آدرس قدیمیمو یادت بره", true, "forget my old address"),
            Sample("این رو فراموش کن", true, "forget this"),
            Sample("این رو حذف نکن", false, "do not delete this"),
            Sample("آدرس خونه‌م رو یادت نره", false, "do not forget my home address"),
            Sample("همونجوری بذار", false, "just leave it"),
            Sample("نگهش دار", false, "keep it"),
            Sample("اگه ازت بخوام این رو حذف کنی، چیکار می‌کنی؟", false, "if I asked you to delete this, what would you do"),
            Sample("فرض کن بهت گفتم پاکش کن، چه کار می‌کنی؟", false, "suppose I told you \"delete it\", what would you do"),
        )
    }

    @Test fun vietnamese() {
        // ---- Tiếng Việt ----
        assertRemember(
            Sample("Hãy nhớ địa chỉ mới của mình nhé", true, "remember my new address"),
            Sample("Nhớ giúp mình là mình dị ứng tôm", true, "keep in mind for me: I am allergic to shrimp"),
            Sample("Ghi nhớ là thứ Sáu mình làm ở nhà", true, "remember I work from home on Friday"),
            Sample("Lưu lại số điện thoại này", true, "save this phone number"),
            Sample("Đừng quên mình họp lúc 9 giờ", true, "do not forget I have a meeting at 9"),
            Sample("Địa chỉ mới nhớ vào nhé", true, "note the new address"),
            Sample("Đừng nhớ số này", false, "do not remember this number"),
            Sample("Không cần lưu thông tin đó", false, "no need to save that information"),
            Sample("Quên đi, để sau nhé", false, "forget it for now, later"),
            Sample("Bạn còn nhớ địa chỉ cũ không?", false, "do you still remember the old address"),
            Sample("Mình nhớ là bạn đã nói rồi", false, "I remember you already said that"),
            Sample("Bạn có nhớ tôi không?", false, "do you remember me"),
            Sample("Bộ nhớ điện thoại đầy rồi", false, "phone storage is full"),
        )
        assertEdit(
            "update",
            Sample("Sửa địa chỉ trong ghi chú giúp tôi", true, "change the address in the note for me"),
            Sample("Cập nhật số điện thoại đã lưu", true, "update the saved phone number"),
            Sample("Chỉnh lại địa chỉ nhà", true, "adjust the home address"),
            Sample("Viết lại cho ngắn gọn", true, "rewrite it more concisely"),
            Sample("Đừng sửa gì cả", false, "do not change anything"),
            Sample("Để nguyên", false, "keep it as is"),
            Sample("Nếu mình chuyển nhà, sửa địa chỉ lại", true, "if I move, change the address"),
            Sample("Đừng edit thông tin đó", false, "do not edit that information"),
        )
        assertEdit(
            "delete",
            Sample("Xóa địa chỉ cũ đi", true, "delete the old address"),
            Sample("Gỡ bỏ mục này", true, "remove this item"),
            Sample("Quên cái đó đi", true, "forget that"),
            Sample("Loại bỏ số điện thoại cũ", true, "remove the old phone number"),
            Sample("Đừng xóa địa chỉ nhà", false, "do not delete the home address"),
            Sample("Đừng quên địa chỉ nhà", false, "do not forget the home address"),
            Sample("Giữ nguyên", false, "keep it as is"),
            Sample("Không cần xóa", false, "no need to delete"),
            Sample("Nếu mình bảo xóa mục này, bạn sẽ làm gì?", false, "if I said delete this item, what would you do"),
            Sample("Giả sử em nói xóa, bạn sẽ xử lý thế nào?", false, "suppose I said delete, how would you handle it"),
            Sample("Đừng delete mục này", false, "do not delete this item"),
        )
    }

    @Test fun indonesian() {
        // ---- Bahasa Indonesia ----
        assertRemember(
            Sample("Ingat ya, saya tidak makan pedas", true, "remember, I do not eat spicy food"),
            Sample("Tolong ingat alamat baru saya", true, "please remember my new address"),
            Sample("Catat ini: hari Jumat saya kerja dari rumah", true, "note it: I work from home on Friday"),
            Sample("Simpan nomor ini", true, "save this number"),
            Sample("Jangan lupa saya alergi kacang", true, "do not forget I am allergic to peanuts"),
            Sample("Hafalkan bahwa saya suka teh hijau", true, "memorize: I like green tea"),
            Sample("Tolong diingat, besok saya pulang cepat", true, "please remember, I go home early tomorrow"),
            Sample("Jangan dicatat", false, "do not remember"),
            Sample("Jangan simpan nomor itu", false, "do not save that number"),
            Sample("Tidak perlu diingat", false, "no need to remember"),
            Sample("Lupakan saja yang tadi", false, "just forget what I just said"),
            Sample("Kamu ingat nggak alamat saya?", false, "do you remember my address"),
            Sample("Masih ingat apa yang saya bilang?", false, "do you still remember what I said"),
            Sample("Aku ingat kamu pernah bilang begitu", false, "I remember you said"),
            Sample("Memori ponsel saya penuh", false, "my phone memory is full"),
            Sample("Buat catatan rapat besok", false, "take notes for tomorrow's meeting (taking notes in an app, not memory)"),
            Sample("Catat bahwa obat ini juga perlu disimpan di kulkas", true, "note: this medicine also goes in the fridge"),
            Sample("Yang ini enggak perlu disimpan", false, "no need to save this"),
            Sample("Catat bahwa tunjangan disimpan di rekening tabungan", true, "note: the allowance goes into the savings account"),
            Sample("Bulan ini tunjangan lupa ditransfer", false, "forgot to transfer the allowance this month"),
            Sample("Kemarin tunjangan dilupakan lagi", false, "the allowance was forgotten again yesterday"),
            Sample("Soal tunjangan lupakan dulu", false, "put the allowance thing aside for now"),
            Sample("Nomor ini jangan disimpan", false, "do not save this number"),
            Sample("Tolong jangan lupa saya alergi udang", true, "please do not forget I am allergic to shrimp"),
        )
        assertEdit(
            "update",
            Sample("Perbarui alamat saya di catatan itu", true, "update my address in that note"),
            Sample("Ubah nomor telepon yang tersimpan", true, "change the saved phone number"),
            Sample("Edit catatan tentang alamat", true, "edit the note about the address (with the English word edit)"),
            Sample("Tulis ulang biar lebih ringkas", true, "rewrite it to be more concise"),
            Sample("Jangan ubah apa pun", false, "do not change anything"),
            Sample("Jangan diedit dulu", false, "do not edit yet"),
            Sample("Kalau saya pindah rumah, ubah alamat saya di catatan", true, "if I move, change my address in the note"),
            Sample("Jangan edit catatan itu", false, "do not edit that note"),
            Sample("Catatan alamat itu juga perlu revisi", true, "the address note needs changing too"),
            Sample("Kamu ngga perlu ganti catatan itu", false, "you do not need to change that note"),
            Sample("Catatan tunjangan itu ganti jadi lima juta", true, "change the allowance note to five million"),
            Sample("Perbarui catatan: tunjangan diubah jadi lima juta", true, "update the note: the allowance is now five million"),
            Sample("Alamatnya jangan ganti dulu", false, "do not change the address yet"),
        )
        assertEdit(
            "delete",
            Sample("Hapus catatan alamat lama", true, "delete the old address note"),
            Sample("Buang catatan itu", true, "throw that note away"),
            Sample("Lupakan nomor lama saya", true, "forget my old number"),
            Sample("Hilangkan catatan itu", true, "remove that note"),
            Sample("Jangan hapus catatan alamat", false, "do not delete the address note"),
            Sample("Jangan lupakan alamat rumah saya", false, "do not forget my home address"),
            Sample("Biarkan saja", false, "leave it like this"),
            Sample("Tidak usah dihapus", false, "no need to delete"),
            Sample("Kalau aku minta kamu menghapus catatan ini, apa yang akan kamu lakukan?", false, "if I asked you to delete this note, what would you do"),
            Sample("Bagaimana jika saya minta kamu menghapus catatan ini?", false, "what if I asked you to delete this note"),
            Sample("Kalau aku bilang hapus, gimana caranya?", false, "if I said delete, what should happen"),
            Sample("Jangan di-delete catatan itu", false, "do not delete that note"),
            Sample("Catatan alamat lama juga perlu dihapus", true, "the old address note should be deleted too"),
            Sample("Catatan itu tidak perlu dihapus", false, "no need to delete that note"),
            Sample("Catatan itu ga usah dihapus", false, "no need to delete that note"),
            Sample("Catatan itu enggak usah dihapus", false, "no need to delete that note"),
            Sample("Catatan itu ngak usah dihapus", false, "no need to delete that note"),
            Sample("Catatan itu kagak usah dihapus", false, "no need to delete that note"),
            Sample("Catatan soal tunjangan dihapus aja", true, "delete the allowance note"),
            Sample("Hapus catatan gaji lama, tunjangan diubah jadi lima juta", true, "delete the old salary note, the allowance is now five million"),
            Sample("Hapus catatan ini, tunjangan diapa-apakan pun saya tidak peduli", true, "delete this note, I do not care what happens to the allowance"),
            Sample("Catatan itu jangan dihapus", false, "do not delete that note"),
            Sample("Hapus? Jangan diapa-apakan dulu", false, "delete? do not touch anything yet"),
        )
    }

    @Test fun englishVerbsInsideAnotherLanguage() {
        assertRemember(
            Sample("Jangan save alamat ini", false, "do not save this address"),
            Sample("Bunu save etme", false, "do not save this"),
            Sample("Đừng save số này", false, "do not save this number"),
        )
        assertEdit(
            "update",
            Sample("Jangan edit catatan itu", false, "do not change that note"),
            Sample("Bunu update etme", false, "do not update this"),
        )
        assertEdit(
            "delete",
            Sample("Jangan delete catatan itu", false, "do not delete that note"),
        )
    }

    @Test fun englishWordsAreNotReadAsAnotherLanguage() {
        val english = listOf(
            "I quite like this one", "I'm tired today", "show me the entire list", "my friend retired last year", "the satire show",
            "the attire is formal", "a tiresome job", "put it on silent", "the silver car", "silly question", "silicon valley",
            "exclusive offer", "the editor is open", "the editorial page", "the project was funded", "it was altered",
            "fusion cuisine", "a guarded answer", "register for the event", "I registered yesterday", "salvage the file",
            "it is recordable", "the exchange cambio rate",
        )
        for (s in english) {
            assertEquals("[delete] \"$s\"", false, MemoryRequests.requested("delete", s, listOf(s)))
            assertEquals("[update] \"$s\"", false, MemoryRequests.requested("update", s, listOf(s)))
            assertRemember(Sample(s, false, "common English words"))
        }
    }

    @Test fun uyghur() {
        assertRemember(
            Sample("ئادرېسىمنى ئەستە تۇت", true, "remember my address"),
            Sample("بۇنى خاتىرىلەپ قويۇڭ", true, "note this down"),
            Sample("بۇنى ئۇنتۇپ قالما", true, "do not forget this"),
            Sample("Adrësimni este tut", true, "remember my address (Latin Uyghur)"),
            Sample("Buni saqlap qoyung", true, "save this (Latin Uyghur)"),
            Sample("بۇنى ئەستە تۇتما", false, "do not remember this"),
            Sample("بۇنى خاتىرىلىمەڭ", false, "do not remember this"),
            Sample("Buni este tutma", false, "do not remember this (Latin Uyghur)"),
            Sample("ئادرېسىم ئېسىڭدىمۇ؟", false, "do you still remember my address"),
            Sample("ئەستە ساقلاش ئىقتىدارى قانداق ئىشلەيدۇ", false, "how does the memory feature work"),
        )
        assertEdit("delete", Sample("بۇنى ئۆچۈرۈۋەت", true, "delete this one"), Sample("بۇنى ئۆچۈرمە", false, "do not delete this one"), Sample("Buni öchürüwet", true, "delete this one (Latin Uyghur)"))
        assertEdit("update", Sample("ئادرېسنى ئۆزگەرت", true, "change the address"), Sample("ئادرېسنى ئۆزگەرتمە", false, "do not change the address"), Sample("Adrësni özgert", true, "change the address (Latin Uyghur)"))
    }

    
    @Test fun everyUiLanguageHasABlock() {
        val resDirs = com.shlok.ezer.core.RepoSources().allResDirs()
        assertTrue("No Android res dirs discovered", resDirs.isNotEmpty())
        val ui = resDirs.flatMap { res ->
            res.listFiles().orEmpty().map { it.name }.filter { it.startsWith("values-") }
                .map { it.removePrefix("values-").removePrefix("b+").substringBefore('+').substringBefore("-r") }
                .filter { it.length in 2..3 }
                .map { if (it == "in") "id" else it }
        }.toSet() + "en"
        val missing = ui - MemoryRequests.languages.toSet()
        assertTrue("UI languages without a memory phrase block: $missing", missing.isEmpty())
    }
}
