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
4. Canlı sipariş: ayrı şifreli sipariş nesnesi (görüşme transcriptinden bağımsız); ürün/ölçü/adet/değişiklikler, doğrulama, onay süresi, Godta 1–99 dakika, Avvis, Klar, Levert, Tidsavbrutt; örnek kayıtlar kesinlikle canlı işlem tetiklemez. Eşzamanlı onay için yetkilendirilmiş atomik geçiş, değişmez sipariş kimliği.
5. Yerel alarm ve TTS; yeni sipariş bildirimi, tekrar, ses seviyesi, dil, titreşim, sessize alma, arka plan/ekran kapalı testleri; aynı siparişte alarm deduplikasyonu.
6. Epson ePOS: mevcut bestilling/ ve DEMO yazdırma mantığına uyumlu 80 mm fiş; yerel ağdan motorun yazdırması, test fişi, kesme, üst/alt boşluk, logo, kopya, durum. Güvenli IP/HTTPS yapılandırması; SSL kontrolleri gevşetilmez. İş sonucu belirsizse otomatik tekrar yok, açık manuel tekrar.
7. SMS: DEMO Apps Script + Traccar için ayrı yetkilendirilmiş AI sipariş entegrasyonu. Godta sonrası SMS; isteğe bağlı Klar SMS; ayrı gönderim makbuzu ve deduplikasyon. Gateway credential telefonda/sunucuda kalır. Apps Script kaynakları GitHub commit ile kendiliğinden deploy olmaz.
8. Geri arama: önce personel tarafından açık onay, müşterinin doğrulanmış numarası, arama nedeni, seçili SIM, aktif çağrı kontrolü, iki yönlü ses testi. Kendiliğinden tekrar arama yok.
9. Token maliyeti: text/audio/cache breakdown, kayıt bazında model fiyatı ve fiyat tarihi; ayrı transkripsiyon maliyeti, NOK kuru, ölçülemeyen maliyeti kesin göstermeme; bütçe uyarıları/limitleri; menü sıkıştırma ve ihtiyaç halinde ürün sorgusu.
10. Birleştirme ve sürüm kapısı: Kotlin/Gradle build, gateway testleri, web testleri, gerçek Samsung telefon + Shizuku iki yönlü ses, 5 saniye silence, çalışma saatleri, ekran kapalı, internet kesintisi, çifte onay/print/SMS, Epson fiziksel fiş, kontrollü SMS teslim testi, veri güvenliği. Başarısız veya ölçülmemiş özellikler etkin gösterilmez.

Kararlı sürümün yerine yeni APK önerilmeden önce yukarıdaki test sonuçları açıkça raporlanır. APK'ya yeni native yetenek veya izin eklenmesi gerektiğinde yeniden derleme kaçınılmaz olabilir; sıradan arayüz ve ayar değişiklikleri web/Firebase'de kalır.

## Aşama 2 — kaynak kodu eklendi (01.12.2026)

- settings.advanced: noise reduction, reasoning, cevap token limiti, transkripsiyon, sessizlik (5 sn), azami görüşme (180 sn), veda mesajları, haftalık saatler ve manuel duraklatma. Oslo saatiyle kapalı aramada sipariş aracı kaldırılır; kayıt anında güncel saat tekrar kontrol edilir.
- Sessizlik ölçümü yerel ses kuyruğu boşaldıktan sonra başlar (500 ms tampon payı); veda için 12 sn üst sınır. Gerçek cihaz testi gerekli.
- Realtime token ayrıntıları ayrı ölçülür. V1 panelinde eksiksiz ayrıntılarla tarife hesabı, diğer kayıtlarda maliyet senaryosu. Transkripsiyon hariç.
- JavaScript sözdizimi, HTML kimlikleri, salı, açılış/kapanış sınırı, duraklatma, yaz saati ve örnek maliyet hesaplaması geçti. Kotlin/Gradle, canlı Realtime ve telefon testleri yapılmadı. Özel günler ve kapalıyken normal aramaya bırakma henüz yok.
- Canlı Firebase, main ve kararlı APK değiştirilmedi. Sonraki aşama: ayrı şifreli canlı sipariş yaşam döngüsü ve personel onayı.
