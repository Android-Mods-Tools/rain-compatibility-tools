# Rain Compatibility Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · Türkçe · [Español](README.es.md)

Rain açılışında aralıklı olarak yaşanan çökmeleri tanılamak için geliştirilmiş bir Root uygulamasıdır. Başlangıçta Android kaynak döndürmezse işlemi bir kez yeniden dener ve Rain arka planda boştayken belleği geri kazanır.

## Gereksinimler

- Android 16 (API 36) veya üzeri, yalnızca `arm64-v8a` (Android 17 QPR2+ dahil). Ana Android profilinde Root erişimi gerekir; sabit bir üst SDK sınırı yoktur.
- Gömülü LSPatch modülüne sahip Rain (`dev.raincord.app`). Uygulama, belirli bir Rain sürümüne veya APK özetine bağlı kalmadan kurulu APK üzerinden gömülü modülü ve ilgili önbelleği belirleyip doğrular.

**Rain için Vector enjeksiyonunu etkinleştirmeyin.** Bu uygulama Rain'in yerleşik LSPatch motorunu kullanır; ikisini birlikte çalıştırmanın cihaz testlerinde açılışta tekrarlayan yerel çökmelere yol açtığı doğrulanmıştır.

## Kurulum ve güncelleme

İmzalı APK'yı [GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) veya [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) üzerinden kurup güncelleyebilirsiniz. Dağıtım paketi Rain'i veya modülünü içermez.

1. Gömülü modül önbelleğini oluşturması için Rain'i bir kez açın.
2. Rain Compatibility Tools'u açın ve **Eksik kaynakları kurtar** anahtarını açıp istendiğinde Root izni verin.
3. Kurtarma, Rain bir sonraki doğal başlatıldığında devreye girer. Rain'i zorla durdurmanız veya cihazı yeniden başlatmanız gerekmez.

**Rain Compatibility Tools'u güncelledikten sonra** uygulamayı bir kez açın. Kurtarma açıksa ve kurulu hook'lar eski sürüme aitse uygulama en güncel hook'ları uygulamaya çalışır. Başarısız olursa **Yeniden dene** düğmesine dokunun veya uygulamayı yeniden açın.

**Rain Compatibility Tools'u kaldırmadan önce** kurtarmayı kapatın veya Rain'in önbelleğini temizleyin. Kurtarmayı kapatmak, kurulu Rain APK'sından özgün modül önbelleğini geri yükler ve bir sonraki doğal başlatmada geçerli olur.

Rain'in önbelleğini temizlemek kurtarma hook'larını kaldırır; kullanmaya devam etmek için Rain'i bir kez açıp kurtarmayı yeniden uygulayın.

## Çökme koruması

Rain açılışında **iki dakika içinde üç çökme** algılanırsa, Rain'in sorunsuz başlayabilmesi için kaynak kurtarma ve bellek temizleme hook'ları otomatik olarak duraklatılır. `ApplicationExitInfo` kontrolü sayesinde normal süreç kapanışları yanlışlıkla çökme sayılmaz.

- **Manuel sıfırlama** — Ana ekranda **Çökme koruması tarafından duraklatıldı** görüntülendiğinde **Çökme korumasını sıfırla** seçeneğine dokunun. Sıfırlama, Rain'in bir sonraki doğal açılışında devreye girer; yalnızca istek kaydedildiyse Rain okuyana kadar duraklatılmış görünmeye devam eder.
- **Otomatik sıfırlama** — Bu modülün veya Rain'in güncellenmesi ya da OS derleme parmak izinin (`Build.FINGERPRINT`) değişmesi algılandığında hook'lar otomatik olarak yeniden etkinleşir.

## Kurtarma ve bellek temizleme kapsamı

- **Başlangıçta kaynak kurtarma** — Yalnızca bir Activity'nin `Context` nesnesi oluşturulurken Android `Resources` için `null` döndürdüğünde **aynı yöntemi aynı argümanlarla bir kez** yeniden çağırır. Geçerli sonuçlara dokunmaz, istisnaları başarı saymaz ve sistem genelindeki `Resources` ile değiştirmez.
- **Arka planda bellek temizleme** — Rain arka plana geçtikten 8 saniye sonra görünür ekran veya pencere olmadığını doğrular; yalnızca bu durumda GPU önbelleklerini küçültmeyi ve Scudo yerel yığınındaki kullanılmayan belleği işletim sistemine iade etmeyi dener. Aramalar, bağlantılar ve kaydırma konumu korunacak şekilde tasarlanmıştır.

## Tanılama ve gizlilik

**Tanılamayı görüntüle**, geçerli günlükteki en son 30 kayda kadar gösterir. Rain'in özel `files/raincompat/` dizininde her biri yaklaşık 32 KB boyutunda iki döngüsel günlük (geçerli ve önceki) tutulur.

- Başlangıç aşamaları, kaynak yeniden deneme sonuçları, arka plan bellek temizleme ve çökme koruması tetiklenme (`crash_guard_blocked`) / sıfırlama (`crash_guard_reset`) olayları zaman damgası ve PID ile kaydedilir.
- Android'in önceki Rain süreçleri için kaydettiği çıkış nedeni, durum kodu, zaman ve PID bilgisi de saklanır.
- Mesajlar, belirteçler, ekran içeriği, ses veya yığın izleri kaydedilmez.

## Desteklenen diller

Uygulama 10 dilin tamamını destekler ve Android 13+ işletim sisteminin uygulama bazlı dil ayarlarıyla (`android:localeConfig`) uyumludur:

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

## Görünüm ve lisans görüntüleyici

- **Material You** — Material 3 (DayNight) kullanır; desteklenen cihazlarda duvar kağıdına uyan Material You (Dynamic Color) varsayılan olarak açıktır ve ana ekrandan değiştirilebilir. Kapalıysa veya desteklenmiyorsa standart mavi tema kullanılır.
- **Açık kaynak lisansları** — Tam ekran liste uygulamayı ve kütüphaneleri ayrı gruplar; ad, lisans veya kimliğe göre arama yapabilir, **Lisans metni** ile **Bildirimler** arasında geçiş yapabilir ve metni kopyalayabilirsiniz.

## Rain üzerinde yapılan değişiklikler

Uygulama, Rain'in `cache/lspatch/dev.raincord.xposed/` altına çıkardığı modül önbelleğine küçük bir Kotlin hook ekler. Uygulama sırasında Android framework hook hedeflerini özellik bazında dinamik olarak çözümler, sonuçları cihazda kalıcı olarak önbelleğe alır ve yüke gömer.

Önbelleği atomik yeniden adlandırma ile değiştirmeden önce Rain APK'sı, gömülü modül ve mevcut önbelleğin bütünlüğünü ve sahipliğini doğrular; bilinmeyen değişiklikler içeren önbelleğin üzerine asla yazmaz.

Kurulu Rain APK'sı, giriş bilgileri, mesajlar ve sistem servisleri değiştirilmez; kalıcı servis veya periyodik yoklama eklenmez.

## Sınırlamalar

- Özgün aralıklı çökme her açılışta tekrarlanmadığından uzun vadeli iyileşme oranı doğrulanmamıştır.
- Daha önce gözlemlenen yerel LSPatch / ART çökmeleri bu Java kaynak yeniden deneme kapsamının dışındadır.
- Tüm cihazlar, OS güncellemeleri veya Rain sürümleriyle uyumluluk garanti edilemez.

## Yayın APK'sı ve derleme ayarları

- **SDK ayarları** — `minSdk 36`, `targetSdk 37`, `compileSdk 37.2`, Android SDK Build Tools `37.0.0`.
- **APK boyutu** — Hem NDK hem CMake yalnızca `arm64-v8a` hedefler; yalnızca desteklenen 10 dil (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`) korunur; R8 kod ve kaynak küçültme etkindir ve gereksiz meta veriler hariç tutulur.
- **JNI** — Rain sürecinin doğrudan yükleyebilmesi için JNI kütüphaneleri APK içinde sıkıştırılmadan saklanır (`useLegacyPackaging = false`).

## Lisans ve geliştirme

Bu uygulama [MIT License](../LICENSE) altında dağıtılır.

[Geliştirici belgeleri](development.md) · [Doğrulama notları](validation.md) · [Derleme ortamı](build-environment.md)

## Geliştirmeye destek olun

Bu projeyi yararlı bulduysanız çalışmalarıma [GitHub Sponsors](https://github.com/sponsors/ryuya0124) üzerinden destek olabilirsiniz.

[![Geliştirmeye destek olun](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
