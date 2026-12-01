# KØL AI v1 — geliştirme planı ve sürüm kapısı

Bu dal kararlı hibrit APK'yı ve main'deki çalışan yönetim panelini değiştirmez. DEMO, BETA ve bestilling korunur. Geliştirme paket adı no.kolgrill.ai.v1dev; final paket/geçiş kararı gerçek testlerden sonra.

## Mimari

- Görünen ana ekran: tek tam ekran WebView; iframe yok. GitHub hedefi /KOL-AI/v1/index.html. Şimdilik sayfa yalnızca geliştirme dalında; APK için gömülü başlangıç sayfası var.
- Android: mevcut telephony/Shizuku ve Realtime motoru, sınırlandırılmış WebMessagePort köprüsü. Sadece belirli komutlar; key veya ham arşiv anahtarı JavaScript'e döndürülmez. İzinler ve hassas komutlar yerel onay gerektirir. Geri tuşu acil motor durdurma ekranı açar.
- Firebase: settings/catalog için SSE değişiklik sinyali ve doğrulanmış snapshot. Bir görüşme başladığında kullanılan ayarlar sabittir. Bağlantı hatasında son doğrulanmış snapshot korunur. İlk açılışta canlı doğrulama gerekli. Yeniden bağlantıda tam snapshot okunabilir.
- Üretim güvenliği: açık Firebase yazma kuralları kaldırılmadan gerçek sipariş/SMS/geri arama etkinleştirilmez. Yetkilendirilmiş personel, imzalı veya sunucu tarafından yetkilendirilmiş komut, tekrar koruması; mümkünse Android Keystore ve sürüm manifesti bütünlük kontrolü. Bu dev sürüm henüz bu güvenlik kapısını karşılamıyor.

## İlk aşama (kaynak kodu hazır, cihaz/derleme testi bekliyor)

- Tam ekran WebView; yerel motor kontrolü, ayar yenileme, Shizuku ve SIM, mute, arşiv, yerel API key diyaloğu.
- Process-owned event-driven sync, önceki geçerli ayarları koruma.
- Web paneli mevcut ayar, menü, görüşme, örnek, token istatistikleri ve eşleştirme işlevlerini temel alır.
- Uzak tarayıcıdan motor komutlarını yürüten eski Compose yaşam döngüsü kaldırıldığı için yeni servis tabanlı uzak komut işleyici henüz gerekli. Mevcut motor komutları yalnızca yerel WebView üzerinden çalışır.
- APK derlenmedi. Staging sayfası main/GitHub Pages'e yayımlanmadı. Gerçek telefon, Firebase ve WebView testleri yapılmadı.

## Kalan özellikler (tek kapsamlı APK hedefi)

1. Sürüm/capability protokolü; web güncelleme önbelleği, son çalışan sürüm, geri alma; servis tabanlı uzaktan komut işleyici. Güvenli yerel API key saklama ve eşleştirme, hiçbir key açık Firebase/GitHub'a yazılmaz.
2. Gelişmiş Realtime ayarları: desteklenen modele göre reasoning, max output, noise reduction, transcription, silence, tam ses çıkışı bitiminden sonra 5 saniye yanıtsızlıkta kısa veda + kapatma, maksimum görüşme, prompt optimizasyonu ve ayrıntılı cached/text/audio kullanım ölçümü.
3. Çalışma saatleri Europe/Oslo: Pazartesi, Çarşamba, Perşembe, Cuma, Cumartesi, Pazar 14:00–22:00; Salı kapalı. Özel gün, manuel duraklatma, son sipariş saati. Kapalıyken bilgi ver veya cevaplama (web ayarı). Prompt dışında motor tarafında zorunlu sipariş kapısı. Kapalıyken sipariş kaydetme yok.
4. Canlı sipariş (sade): yalnızca yeni, müşteri tarafından doğrulanmış sipariş talebi; şifreli sipariş nesnesi, içerik ve arayan numarası, 1–99 dakika personel seçimi ve tek Godta düğmesi (Epson + SMS); Avvis yalnızca yanlış talebi işleme almamak için. Klar/Levert, mutfak takip ve gereksiz durum ekranları yok. Örnek kayıtlar canlı işlem tetiklemez. Yetkili atomik onay, değişmez sipariş kimliği, yazdırma ve SMS için ayrı makbuz ve tekrar koruması.
5. Yerel alarm ve TTS; yeni sipariş bildirimi, tekrar, ses seviyesi, dil, titreşim, sessize alma, arka plan/ekran kapalı testleri; aynı siparişte alarm deduplikasyonu.
6. Epson ePOS: mevcut bestilling/ ve DEMO yazdırma mantığına uyumlu 80 mm fiş; yerel ağdan motorun yazdırması, test fişi, kesme, üst/alt boşluk, logo, kopya, durum. Güvenli IP/HTTPS yapılandırması; SSL kontrolleri gevşetilmez. İş sonucu belirsizse otomatik tekrar yok, açık manuel tekrar.
7. SMS: DEMO Apps Script + Traccar için ayrı yetkilendirilmiş AI sipariş entegrasyonu. Yalnızca Godta sonrası tahmini hazır olma dakikasını içeren tek SMS; ayrı gönderim makbuzu ve deduplikasyon. Gateway credential telefonda/sunucuda kalır. Apps Script kaynakları GitHub commit ile kendiliğinden deploy olmaz.
8. Geri arama — kapsam dışı. AI yalnızca gelen aramaları cevaplar; giden arama özelliği veya komutu eklenmez.
9. Token maliyeti: text/audio/cache breakdown, kayıt bazında model fiyatı ve fiyat tarihi; ayrı transkripsiyon maliyeti, NOK kuru, ölçülemeyen maliyeti kesin göstermeme; bütçe uyarıları/limitleri; menü sıkıştırma ve ihtiyaç halinde ürün sorgusu.
10. Birleştirme ve sürüm kapısı: Kotlin/Gradle build, gateway testleri, web testleri, gerçek Samsung telefon + Shizuku iki yönlü ses, 5 saniye silence, çalışma saatleri, ekran kapalı, internet kesintisi, çifte onay/print/SMS, Epson fiziksel fiş, kontrollü SMS teslim testi, veri güvenliği. Başarısız veya ölçülmemiş özellikler etkin gösterilmez.

Kararlı sürümün yerine yeni APK önerilmeden önce yukarıdaki test sonuçları açıkça raporlanır. APK'ya yeni native yetenek veya izin eklenmesi gerektiğinde yeniden derleme kaçınılmaz olabilir; sıradan arayüz ve ayar değişiklikleri web/Firebase'de kalır.

## Aşama 2 — kaynak kodu eklendi (01.12.2026)

- settings.advanced: noise reduction, reasoning, cevap token limiti, transkripsiyon, sessizlik (5 sn), azami görüşme (180 sn), veda mesajları, haftalık saatler ve manuel duraklatma. Oslo saatiyle kapalı aramada sipariş aracı kaldırılır; kayıt anında güncel saat tekrar kontrol edilir.
- Sessizlik ölçümü yerel ses kuyruğu boşaldıktan sonra başlar (500 ms tampon payı); veda için 12 sn üst sınır. Gerçek cihaz testi gerekli.
- Realtime token ayrıntıları ayrı ölçülür. V1 panelinde eksiksiz ayrıntılarla tarife hesabı, diğer kayıtlarda maliyet senaryosu. Transkripsiyon hariç.
- JavaScript sözdizimi, HTML kimlikleri, salı, açılış/kapanış sınırı, duraklatma, yaz saati ve örnek maliyet hesaplaması geçti. Kotlin/Gradle, canlı Realtime ve telefon testleri yapılmadı. Özel günler ve kapalıyken normal aramaya bırakma henüz yok.
- Canlı Firebase, main ve kararlı APK değiştirilmedi. Sonraki aşama: ayrı şifreli canlı sipariş yaşam döngüsü ve personel onayı.

## Aşama 3 — kullanıcı kapsamı (01.12.2026)

- Yeni sipariş -> sesli uyarı -> personel dakika seçer -> Godta -> Epson fişi ve SMS ayrı işlemlerle tetiklenir. Başarı/başarısız/belirsiz durumları ayrı gösterilir. Onaylanmış talep aktif yeni sipariş listesinden çıkar; arşiv korunur. Sipariş düzenleme yalnızca yanlış anlaşılmayı düzeltmek için gerekli olursa sade biçimde yapılır. Otomatik kabul yok.
- AI hazırlama süresi söylemez; motor promptundan eski tahmini dakika çıkarıldı. Müşteri siparişi açıkça onayladıktan ve kayıt başarıyla alındıktan sonra, doğrulanmış üretim SMS entegrasyonu mevcut olduğunda, görüşmede bir defa: «Du får en SMS fra oss med beskjed om når bestillingen er klar til henting.» Ardından kısa veda. İkinci kez kaydetme veya aynı bildirimi yineleme yok. Sipariş verilmemiş, kayıt başarısız, kapalı ya da SMS erişimi doğrulanmamış ise SMS sözü verilmez. Bir kez anonsu uygulama düzeyinde kontrol et; gerçek ses testi gerekli.
- SMS örneği: «Hei! Bestillingen din er bekreftet og forventes å være klar til henting om 20 minutter. Mvh KØL Grill & Pizza.» 20 yerine personelin seçtiği süre. Onay zamanına göre hesaplanır. Belirsiz gönderim tekrar otomatik tetiklenmez.
- Bu değişiklik planı daraltır ve motorun tahmini süre metnini kaldırır. Canlı sipariş onayı, sesli uyarı, Epson, SMS ve bir defalık SMS anonsu henüz uygulanmış veya test edilmiş değildir.

## Aşama 3–4 — ilk kaynak uygulaması (01.12.2026)

- Telefon tarafından doğrulanan sipariş talebi ayrı AES-GCM şifreli yerel deftere kaydedilir; Firebase /v1orders altında şifreli kopya ve tekrar gönderim kuyruğu. Aynı çağrı kimliği yeniden yeni sipariş oluşturmaz. 200 kayıt kapasitesi; otomatik silme yok. WebView yalnızca eşleştirilmiş anahtarla çözer; uzaktaki tarayıcı şimdilik salt okunur ve manuel yenileme. Yerel WebView sürüm değişimini mevcut durum kontrolünden alır. Örnek ve eski görüşme kayıtları yeni sipariş listesine dahil edilmez.
- Sade kartta 1–99 dakika, Avvis ve Godta görünür. Godta üretim göndericileri ve güvenlik kapısı tamamlanana kadar kasıtlı olarak devre dışı. Avvis yerel Android onayıyla. Gerçek onay, atomik iki iş rezervasyonu ve iş sonuçları henüz uygulanmadı.
- Android TTS sesli uyarı (Norveççe/Türkçe, ayarlanabilir metin, ses seviyesi, 0 veya 10–300 sn tekrar); ses hizmeti yoksa bip. Görüşme sürerken alarm susar, bittikten sonra çalışır. Bekleyen talep kalmayınca durur; 60 sn susturma. Arka plan, ekran kapalı ve DND davranışı cihazda doğrulanmalı. OpenAI çağrısı kullanmaz.
- Kontrol: JavaScript syntax ve HTML kimlikleri; alarm ayar sınırları (0,101%, tekrar 0/9, dil), kaynaklar arası bağlantı ve kilit kontrolleri başarılı. Android derleme/gerçek cihaz testi yok. Firebase canlı yazımı yok. Üretim SMS vaadi henüz kapalı.
- Sırada Epson native ePOS göndericisi ve güvenli SMS Gateway sözleşmesi. Mevcut DEMO kaynakları incelendi: Epson SOAP endpoint; Apps Script + Traccar ayrı dağıtım ve dedupe gerektirir. DEMO/BETA/bestilling değiştirilmedi.


## Aşama 5–6 — Epson ve SMS Gateway kaynak uygulaması (01.12.2026)

- Yerel telefon motorunda Epson ePOS HTTPS göndericisi: varsayılan 192.168.1.25, local_printer; 80 mm fiş için metin tabanlı ürün özeti, tahmini hazır olma saati ve kesme. TLS sertifika doğrulaması kapatılmaz; cihazın gerçek sertifikası ve fiş biçimi fiziksel test gerektirir.
- Ayrı AI Apps Script/Traccar köprüsü: `KOL-AI/v1/integrations/ai-sms.gs`. DEMO Gateway değiştirilmez. Ayrı dağıtım, Script Properties içinde AI_SMS_SECRET, TRACCAR_TOKEN, TEST_PHONE; TEST varsayılan, LIVE açık yerel kurulum ve doğrulama gerektirir. İmzalı zaman sınırlı istekler, günlük sınır, kilitli kalıcı sipariş kimliği rezervasyonu ve belirsiz sonuçta tekrar göndermeme. Google Apps Script tarafından kabul veya Traccar yanıtı gerçek SMS teslimi değildir.
- Yerel güvenli bağlantı ayarları Android Keystore ile şifrelenir; URL/HMAC gizli anahtarı Firebase ve JavaScript'e verilmez. Fiziksel fiş ve test SMS onayı, LIVE kontrolü ve açık yerel etkinleştirme olmadan Godta devreye girmez. Motor yeniden başladığında canlı etkinleştirme kapanır. Firebase yetkilendirme ve üretim güvenlik kapısı hâlâ ayrı aşamadır.
- Godta: 1–99 dakika, gerçek kayıt ve geçerli Norveç mobil numarası; yerel personel onayından sonra şifreli defterde iki iş birlikte rezerve edilir. Epson ve SMS sonuçları ayrı kaydedilir. Ağ veya süreç kesintisinde gönderilmemiş/belirsiz durum işaretlenir; kör otomatik tekrar yok. Onaylanan sipariş geçmişe geçer. Şimdilik uzaktan web tarayıcısından onay yok; yalnız telefonun WebView'i.
- AI kaydedilmiş talep, SMS hazır ve geçerli arayan numarası varsa görüşme başına bir defa SMS ile hazır olma zamanının bildirileceğini söylemek üzere kapanış yanıtı oluşturur. AI kendi dakika tahmini vermez. Gerçek konuşma testi yapılmadı.
- Test: JavaScript ve Apps Script sözdizimi, HTML kimlikleri, kaynak bağlantıları, 13 simülasyon (geçersiz imza, TEST/LIVE, geçersiz numara/dakika, eski istek, tekrar kimliği, zaman aşımı, yarım kalmış iş dahil) geçti; yalnızca sahte sağlayıcı çağrıları kullanıldı. Android derlenmedi, Apps Script dağıtılmadı, gerçek fiş veya SMS gönderilmedi. Mevcut APK, main, canlı Firebase, DEMO/BETA/bestilling değişmedi.
- Kalan: Firebase yetkilendirme ve servis tabanlı güvenli uzaktan komut, güvenlik ve kaynak optimizasyonu, kapsamlı derleme/cihaz/gerçek gönderim testleri. Tek kapsamlı APK yayınından önce bu kapılar tamamlanmalıdır.

## Kapsam güncellemesi

Kullanıcı kararı: müşteriyi geri arama özelliği iptal edildi. Yeni giden arama işlevi geliştirilmeyecek. Sıradaki aşama güvenlik ve optimizasyon, ardından kapsamlı test ve tek APK yayını.


## Aşama 8 — güvenlik ve optimizasyon kaynak uygulaması (01.12.2026)

- **Cihaza özel imzalı ayarlar:** V1 paneli eski `/settings` ve `/catalog` düğümlerine artık yazmaz. Eşleştirme anahtarı ile HMAC-SHA256 imzalı `/v1config/{deviceId}/{settings|catalog}` zarfları kullanılır. İmza cihaz, veri türü, artan revizyon ve JSON içeriğine bağlıdır. Panel ETag/If-Match ile çakışmayı engeller; motor imza, şema ve geri alınmış revizyonu doğrular. İlk kurulumda V1 eşleştirmesi yapıp eski ayarları açıkça aktar ve menüyü imzalı kaydet. Bu işlem kaynak menüyü değiştirmez. İlk başlatmada iki imzalı canlı veri gerekir. Geçersiz imzada yeni sipariş engellenir; bağlantı kopmasında son geçerli ayar en fazla 5 dakika taze kabul edilir.
- **Ağ tasarrufu:** Firebase SSE'de tam put olayı doğrudan doğrulanıp uygulanır; yalnız kısmi olayda ilgili veri tekrar GET edilir. Menü metni imzaya göre önbelleğe alınır. GitHub arayüzü ETag/If-None-Match, son başarılı bağlantı önbelleği, önceki sürüm ve yeni sayfa köprü el sıkışmasıyla otomatik geri dönüş. GitHub Pages TLS ve kaynak yolu denetimi; imzalı web yayın zinciri henüz yok.
- **OpenAI anahtarı:** Android Keystore + AES-GCM yerel şifreli kalıcı kayıt. WebView, Firebase ve GitHub'a verilmez. Anahtar/krediyle ilgili belirli API hatalarında otomatik cevap kapatılır; son Realtime durumu gösterilir.
- **Uzaktan onay:** Yerel onayla en fazla 8 saat açılan süreç tabanlı SSE oturumu; imzalı komut, zaman ve tekrar kontrolü, sipariş ID/dakika imzaya dahil, motorun yetkili yerel sipariş defteri atomik geçişi. Tarayıcı sonucu imzalı SSE ack ile bekler; otomatik komut tekrarı yok. Uzaktaki sipariş kopyası manuel yenilenir; otomatik canlı uzaktan liste henüz yok. Giden müşteri araması yok.
- **WebView:** Yalnız belirli HTTPS sayfası ve kaynaklar, CSP, sınırlı mesaj köprüsü; 28 UI komutu kaynakta karşılık buldu. Son başarılı sayfa JS bağlantısından sonra kaydedilir. WebView güncellemesi telefon motorundan bağımsız. Açık veritabanının silme, hizmet engelleme ve eski imzalı verinin yeniden sunulması riskini tamamen gidermez; yerel imza, revizyon ve tazelik kontrolleri azaltır.
- **Firebase Rules — öneri, uygulanmadı:** `security/database.rules.proposed.json` ayrı kimlik doğrulamalı V1 dağıtımı için deny-by-default ve cihaz sahibine bağlı erişim taslağıdır. Mevcut Firebase kurallarının yerine YAPIŞTIRILMAMALIDIR. Şimdiki REST istemcileri Firebase Auth token entegrasyonunu henüz içermiyor; bu kurallar uygulanırsa mevcut bağlantılar kapanır. Üretim öncesinde Auth, owner kayıtları, ayrı test projesi/rules emulator ve geçiş doğrulaması yapılmalı. HMAC erişim kurallarının yerini tutmaz.
- **Testler:** JavaScript sözdizimi, HTML ID ve 28 komut eşleşmesi; 7 sahte ağ/örnek imza iş akışı (boş veri, kayıt, ETag çakışması, içeriğe müdahale, yanlış veri türü, geçersiz revizyon, eşleştirme değişimi) başarılı. Gerçek HMAC çapraz dil/Android, Firebase SSE canlı bağlantısı, Android Keystore, WebView, alarm, Epson, Apps Script ve SMS henüz cihazda doğrulanmadı. Açık kurallar değiştirilmedi, hiçbir canlı veri yazılmadı veya gönderim yapılmadı. APK derlenmedi/yayınlanmadı. Bir sonraki adım Firebase Auth geçişini ve kalan güvenlik kapılarını tamamlamak, sonra derleme ve gerçek test.
