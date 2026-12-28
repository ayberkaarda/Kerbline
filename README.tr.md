<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Kerbline" width="340">
</picture>

**Teslimat siparişlerini hareket halindeki kuryelere dağıtan, alıcıya verilen saati tutan ve her siparişin neden o kuryeye gittiğini söyleyebilen dağıtım motoru.**

[English](README.md) | Türkçe

[![CI](https://github.com/ayberkaarda/Kerbline/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Kerbline/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/live.png" alt="Kerbline konsolunda canlı operasyon: on altı kuryeli Ljubljana haritası, K-10 kuryesinin dört duraklı rotası, kuryesiz iki sipariş ve riskteki dört söz" width="900">

</div>

> **Ön sürüm.** Altı fazın tamamı bitti ve entegrasyon, arıza, yük ve tarayıcı testleriyle doğrulandı. Henüz etiketli bir sürüm yok. Ayrıntı: [Proje durumu](#proje-durumu).

**Sorun.** Sipariş hiç durmadan gelir, kuryeler hareket eder, kimi teklifi geri çevirir, kiminin sinyali kopar. Bir plan, yapıldığı anda eskimeye başlar. Kerbline her saniye yeniden planlar, yalnızca hâlâ geçerli olanı kaydeder ve kaç örnek çalışırsa çalışsın bir siparişi iki kuryeye vermez.

**Göz atmaya değer:**

- **Önce planla, sonra kontrol et.** Her tur, kilit almadan bir anlık görüntü üzerinde plan yapar. Kaydederken yalnızca kuryesi bu arada değişmiş olan parçaları atar ([ADR-0003](docs/adr/0003-plan-first-check-later.md)).
- **Her atamanın bir nedeni var.** Motor her teklifle birlikte karşılaştırdığı kuryeleri, her birinin maliyetini ve elenenlerin hangi kurala takıldığını saklar ([ADR-0011](docs/adr/0011-people-can-overrule-the-plan.md)).
- **Bir örnek ölür, hiçbir sipariş takılmaz.** Örnekler şehri süreli kiralarla paylaşır. On iki denemede, ölen örneğin bölgesindeki sipariş ortanca 10,6 saniyede, en kötü 22,4 saniyede teklif aldı ([ADR-0014](docs/adr/0014-zones-and-leases.md)).
- **Kendi kurye dizinimiz.** Hareket halindeki 10.000 kurye arasından en yakın 10'u 23 mikrosaniyede bulur. PostGIS ile karşılaştırması da var ([ADR-0006](docs/adr/0006-an-index-of-our-own.md)).
- **Gerçek sokaklar.** Yol süreleri, programla birlikte gelen Ljubljana yol ağından hesaplanır ([ADR-0007](docs/adr/0007-travel-times-on-streets.md)).
- **Aynı on günde üç strateji.** Bütün rotayı planlamak siparişlerin %94,5'ini, en yakın kuryeyi seçmek %89,3'ünü zamanında yetiştirdi. Küçük örnekler kesin en iyi çözümle de karşılaştırıldı ([docs/strategies.md](docs/strategies.md)).
- **Telefonlara güvenilmez.** Geç, iki kez ya da yanlış sırayla gelen veya şehrin öbür ucunu gösteren konumlar ayıklanır ([ADR-0004](docs/adr/0004-where-couriers-are.md)).

## Demo

<img src="docs/images/demo.webp" alt="Konsol kaydı: kuryeler haritada hareket ediyor, bir sipariş her kuryenin maliyetiyle açılıyor ve operatör gerekçe yazıp onaylayarak siparişi başka bir kuryeye veriyor" width="900">

Kayıt, simüle şehirle çalışan bir yığına bağlı gerçek konsolu gösteriyor. Operatör bir siparişi açıyor, her kuryenin maliyetini görüyor ve siparişi başkasına veriyor.

## Özellikler

- Alış ve bırakış noktası, hazır olma saati, söz verilen aralık ve boyut taşıyan **siparişler**. Vardiyası, aracı, kapasitesi ve canlı konumu olan **kuryeler**.
- **Birleştirme.** Hiçbir söz bozulmuyorsa bir rotada birden çok sipariş taşınır.
- Kuryenin kabul ettiği, reddettiği ya da süresini geçirdiği **teklifler**.
- Kurye susarsa, geride kalırsa, siparişi geri verirse ya da vardiyası biterse **yeniden atama**.
- Kuryeler ilerledikçe değişen **varış saatleri** ve bir söz riske girince uyarı.
- **Elle müdahale.** Atama, geri alma, sabitleme, sabitlemeyi kaldırma ve iptal. Konsol her seferinde gerekçe ve onay ister.
- Operatör ve alıcı için **canlı akışlar** (server-sent events). Alıcı kuryeyi yalnızca siparişi yoldayken görür ([ADR-0013](docs/adr/0013-what-a-recipient-may-see.md)).
- Okuma, mağaza, kurye, operatör ve yönetim rolleri olan **API anahtarları**. Yalnızca özetleri saklanır.
- Sabit tohumla çalışan **şehir simülatörü**: öğle yoğunluğu, geciken mutfaklar, trafik, retler ve kopan sinyaller.
- Masaüstü ve telefon için **web konsolu**. Haritası başka hiçbir sunucuya istek atmaz.

Kapsam dışı: ödeme, kurye maaşı, öğrenilmiş varış tahminleri ve yerel mobil uygulamalar.

## Mimari

```mermaid
flowchart LR
  UI["Web console<br/>React + TypeScript"]
  SHOP["Shops"]
  PHONE["Phones of couriers"]
  subgraph Service["Kerbline (Spring Boot, any number of instances)"]
    API["HTTP API and live streams"]
    JUDGE["Judges positions"]
    INDEX["Couriers in memory<br/>grid index"]
    PLAN["Planner<br/>one round per second<br/>for the zones it holds"]
  end
  K[("Kafka<br/>positions")]
  R[("Redis<br/>last places, news")]
  PG[("PostgreSQL<br/>orders, routes, offers,<br/>leases, history")]
  OBS["Prometheus / Tempo / Grafana"]

  UI -- "board, stream, overrides" --> API
  SHOP -- orders --> API
  PHONE -- "positions, answers" --> API
  API --> K --> JUDGE --> R --> INDEX --> PLAN
  API <--> PG
  PLAN -- "snapshot, then offers" --> PG
  Service -.-> OBS
```

**Kritik yol: tur plan yaparken dünya değişir**

```mermaid
sequenceDiagram
  participant P as Planner
  participant DB as PostgreSQL
  participant D as Dispatcher
  P->>DB: renew leases, read orders and couriers with their versions
  Note over P: plans for half a second at most, without locks
  D->>DB: gives an order to K-07, whose version grows
  P->>DB: offer to K-07: other version, dropped
  P->>DB: offer to K-10: same version and same lease, stored
  Note over P: the dropped order is planned again in the next round
```

Durumlar, hata senaryoları ve veri akışı [docs/architecture.md](docs/architecture.md) içinde, gerekçeler [docs/adr/](docs/adr/) altında.

## Garantiler

| Söz | Neden tutar |
|---|---|
| Bir siparişin en fazla bir kuryesi olur | Başka bir durumu hem alan modeli hem de veritabanındaki benzersiz dizin ve tetikleyiciler reddeder. Bir test planlayıcıları, yanıtları ve iptalleri yarıştırır ([ADR-0001](docs/adr/0001-postgresql-is-the-truth.md)) |
| Hiçbir kurye kapasitesinden fazlasını taşımaz, her alış bırakıştan önce gelir | Veritabanı her rotayı kaydederken denetler. Özellik testleri stratejilerin ürettiği her rotaya bakar |
| Yeni bir sipariş, kabul edilmiş bir siparişin sözünü bozmaz | Aynı kurallar bütün stratejiler için geçerlidir ([ADR-0008](docs/adr/0008-three-strategies-one-set-of-rules.md)). Bir sözü ancak operatör, uyarıyı gördükten sonra bozabilir |
| Bir dakikadan eski bir konumla kimseye plan yapılmaz | Daha eski okumalar sayılmaz ([ADR-0004](docs/adr/0004-where-couriers-are.md)) |
| Donup kalmış bir örnek eski planını kaydedemez | Her kiranın, aynı işlem içinde denetlenen bir dönem numarası vardır ([ADR-0014](docs/adr/0014-zones-and-leases.md)) |
| Güncel plana dayanmayan bir müdahale reddedilir | Müdahale, operatörün gördüğü kurye sürümünü taşır |

## Ekran görüntüleri

Simüle şehirle çalışan yığından, görünmez bir tarayıcıyla alındı. Bütün siparişler ve kuryeler uydurmadır.

### Neden bu kurye

Her kuryenin maliyeti kalem kalem, elenenlerin de neye takıldığı.

![K-10 kuryesine teklif edilen 4254 numaralı sipariş: haritada rotası, her kuryenin maliyet tablosu ve bir söz bozulacağı için elenen kuryeler](docs/images/order.png)

### Elle müdahale

Müdahale bir gerekçe ister.

![4251 numaralı siparişi başka bir kuryeye verme penceresi: varış saatleri, maliyetler ve gerekçe](docs/images/override.png)

Bir sözü bozacaksa konsol bunu kaydetmeden önce söyler.

![Onaydan önceki uyarı: K-08, söz verilen süre bittikten dört dakika sonra varacak](docs/images/promise.png)

### Telefon

<p>
  <img src="docs/images/live-phone.png" alt="Telefonda canlı operasyon" width="260">
  <img src="docs/images/order-phone.png" alt="Telefonda bir sipariş ve maliyetleri" width="260">
  <img src="docs/images/override-phone.png" alt="Telefonda elle müdahale" width="260">
</p>

## Modüller

| Modül | İçerik |
|---|---|
| `domain` | Siparişler, rotalar ve konumların değerlendirilmesi. Yalnızca JDK'ye bağlıdır |
| `geo` | Izgara dizini, yol ağı ve yol süreleri. Yalnızca JDK |
| `planning` | Üç strateji ve hepsinin uyduğu kurallar. Çatı bağımlılığı yok |
| `server` | API, konumlar, planlama turları, teklifler, bölgeler ve akışlar |
| `simulator` | Karşılaştırma için uydurma günler, demodaki canlı şehir ve yük testi |
| `web` | Konsol. API tipleri [docs/openapi.json](docs/openapi.json) dosyasından üretilir, dosyayı bir test güncel tutar |

## Teknolojiler

| Alan | Seçim |
|---|---|
| Dil | Java 25, TypeScript |
| Servis | Spring Boot 4.2, Spring Security, `JdbcClient` ile açık SQL |
| Veri | PostgreSQL 18, Flyway, Kafka 4.4, Redis 8. PostGIS yalnızca karşılaştırma için |
| Canlı akış | Server-sent events ([neden](docs/adr/0012-changes-as-they-happen.md)) |
| Konsol | React 19, Vite, TanStack Query, düz CSS, canvas harita |
| İzlenebilirlik | Micrometer, OpenTelemetry, Grafana |
| Testler | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright |

## Hızlı başlangıç

**Gerekenler:** Docker ve Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Kerbline.git
cd Kerbline
docker compose up --build --wait
```

http://localhost:3000 adresini açıp "Open the sample city" düğmesine basın. On altı simüle kurye ve siparişleri bir dakika içinde hareketlenir. API http://localhost:8080 adresinde, belgesi http://localhost:8080/docs adresinde.

Kendi siparişinizi gönderin (Linux ya da Git Bash):

```sh
KEY="Authorization: Bearer demo-admin-key-change-me-0123456789"
JSON="Content-Type: application/json"
at() { date -u -d "$1" +%Y-%m-%dT%H:%M:%SZ; }

curl localhost:8080/v1/orders -H "$KEY" -H "$JSON" -d "{
  \"reference\": \"first-order\", \"size\": 1,
  \"pickup\":  {\"name\": \"Copper Ladle\", \"latitude\": 46.0510, \"longitude\": 14.5060},
  \"dropoff\": {\"name\": \"9 Cinder Row\", \"latitude\": 46.0560, \"longitude\": 14.5100},
  \"readyAt\": \"$(at now)\", \"dueFrom\": \"$(at now)\", \"dueUntil\": \"$(at '+45 minutes')\"}"
```

Bir saniye sonra sipariş teklif edilmiş olur. Yanıttaki `id` değerini aşağıdaki adrese koyunca kimlerin karşılaştırıldığını görürsünüz:

```sh
curl localhost:8080/v1/orders/$ID/history -H "$KEY"
```

```json
{"assignments": [{"courierId": "K-08", "madeBy": "matching", "candidates": [
  {"courierId": "K-08", "chosen": true,  "cost": {"riding": 10.7, "waiting": -9.1, "delay": 5.6, "tight": 0.0, "late": 0.0, "total": 8.9}},
  {"courierId": "K-11", "chosen": false, "cost": {"riding": 12.3, "waiting": -10.1, "delay": 6.2, "tight": 0.0, "late": 0.0, "total": 10.3}}]}]}
```

(Kısaltıldı. Sayılar o ana göre değişir.)

| Ayar | Anlamı |
|---|---|
| `KERBLINE_PORT`, `KERBLINE_WEB_PORT`, `KERBLINE_GRAFANA_PORT` | Makinedeki portlar: 8080, 3000 ve 3001 |
| `docker compose --profile two up --build --wait` | Bölgeleri paylaşan ikinci bir örnek ekler |
| `docker compose stop city` | Simüle şehri durdurur |
| `docker compose down -v` | Her şeyi durdurur ve verileri siler |

## İzlenebilirlik

```sh
KERBLINE_TELEMETRY=true docker compose --profile observability up --build --wait
```

http://localhost:3001 adresindeki Grafana'da Kerbline adlı bir pano var: tutulan sözler, en uzun süredir kurye bekleyen sipariş, sinyali olmayan kuryeler, planlama turları, el değiştiren bölgeler ve konumların gecikmesi.

<img src="docs/images/grafana.png" alt="Simüle şehirle Kerbline Grafana panosu" width="900">

## Ölçümler

Sunucu, veritabanları ve yük aynı masaüstü bilgisayarda (AMD Ryzen 5 7600) çalıştı.

| Ölçüm | Sonuç |
|---|---:|
| Tek örneğin değerlendirdiği konum, 4 gönderici | Saniyede 45.955, görünmesi 10,5 ms (p50), 20,9 ms (p99) |
| Tek örneğin değerlendirdiği konum, 16 gönderici | Saniyede 114.892, görünmesi 81,3 ms (p50), 221,4 ms (p99) |
| 10.000 kurye içinden en yakın 10 | 23 µs (p50), en fazla 67 µs (p99) |
| Örneğin öldürülmesinden bölgesinin yeniden teklif almasına kadar | 10,6 sn (12 denemenin ortancası), 22,4 sn (en uzunu) |

Konumlar on iki saniye boyunca 100'lük gruplarla gönderildi. Yöntem, bütün satırlar ve sayıların neyi söylemediği: [docs/benchmarks.md](docs/benchmarks.md).

Günde 300 sipariş ve 30 kuryeyle simüle on günde stratejiler:

| Strateji | Zamanında | Sipariş başına kilometre |
|---|---:|---:|
| En yakın kurye | %89,3 | 4,47 |
| Toplu eşleştirme (varsayılan) | %94,5 | 3,50 |
| Yerel aramalı ekleme | %93,3 | 3,51 |

Bu günler uydurmadır. Stratejileri birbiriyle karşılaştırır, gerçek bir şehirde ne olacağını söylemez: [docs/strategies.md](docs/strategies.md).

## Testleri çalıştırma

```sh
./gradlew build                        # biçim, statik analiz, bütün testler; Docker gerekir
cd web && pnpm install
pnpm lint && pnpm test && pnpm build   # konsol
docker compose stop city               # tarayıcı testleri sakin bir yığın ister
pnpm e2e                               # çalışan yığına karşı konsol
```

`scripts/smoke.sh` çalışan bir yığını dışarıdan denetler. `scripts/failure/` bir örneği öldürür; Redis, Kafka ve PostgreSQL'i durdurur.

## CI

Her pull request şu işlerden geçmek zorundadır:

| İş | Denetim |
|---|---|
| `build` | Uyarıları hata sayan Error Prone, biçim; gerçek PostgreSQL, Kafka ve Redis ile birim, özellik ve entegrasyon testleri |
| `web` | Tipler, lint, biçim, bileşen testleri, üretim derlemesi |
| `stack` | İki örnekli Compose yığını dışarıdan: duman testi, bir örneğin öldürülmesi, masaüstü ve telefonda erişilebilirlik denetimli tarayıcı testleri, simüle şehir |
| `dependencies` | İki derlemenin kilitli bağımlılıklarındaki bilinen açıklar |

## Güvenlik notları

- `docker-compose.yml` içindeki anahtarlar ve parolalar örnektir. Başka yerde kullanmayın.
- Demo yığınının konsolu örnek anahtarı herkese verir. Bunu kapatmak için `KERBLINE_SAMPLE_KEY` değerini boş bırakın.
- Mağaza anahtarı bütün mağazaların siparişlerinde geçerlidir. Tek bir mağazaya değil, işletmecinin sistemine aittir.
- Konumlar kişisel veridir. Ham okumalar bir gün sonra silinir, alıcı kuryeyi yalnızca kendi siparişi yoldayken görür.
- Servis, tabloları değiştiremeyen bir veritabanı rolüyle çalışır. Geçişleri ayrı bir süreç, ayrı bir rolle uygular.
- Compose portları yalnızca yerel adreste açar. Sağlık ve ölçüm uçları dışarı açılmayan ayrı bir porttadır. Anahtarlar bir başlıkta taşındığı için servisin önüne TLS koyun.

## Proje durumu

| Faz | Kapsam | Durum |
|---|---|---|
| 1 | Siparişler, kuryeler, konumlar, en yakın kurye | Bitti |
| 2 | Konum dizini, yol ağı, yol süreleri, varış saatleri | Bitti |
| 3 | Toplu eşleştirme, çok duraklı rotalar, strateji karşılaştırması | Bitti |
| 4 | Teklifler, yeniden atama, elle müdahale, açıklamalar, canlı akışlar | Bitti |
| 5 | Bölgeler ve devralma, izlenebilirlik, arıza ve yük testleri | Bitti |
| 6 | Web konsolu | Bitti |

### Bilinen sınırlar

- Yol süreleri sokakları bilir, o anki trafiği bilmez.
- Yalnızca Ljubljana'nın sokakları dahildir. Başka yerlerde motor, üçte bir uzatılmış kuş uçuşu mesafeyi kullanır. Başka bir şehir için yeni bir yol dosyası ve konsol için yeni bir harita gerekir.
- Bir örnek öldükten sonra bölgeleri en fazla on saniye, yani bir kira süresi kadar bekler.
- Bölgelerin boyutu aynıdır, sipariş sayısı değil. Yoğun bir merkez, geri kalan her yerden daha fazla iş olabilir.
- Konsol bütün kuryelerin yolunu yalnızca sayıları azken çizer. Sonrasında yalnızca seçileni çizer.
- Geçmiş kişiyi değil anahtarı gösterir. Her operatöre ayrı bir anahtar verin.

## Proje yapısı

```
domain/       siparişler, rotalar, konumlar
geo/          kurye dizini, sokaklar, yol süreleri
planning/     stratejiler ve kurallar
server/       servis, veritabanı geçişleri ve testleri
simulator/    karşılaştırma, örnek şehir, yük testi
web/          konsol
deploy/       Grafana panosu
scripts/      duman testi, arıza testleri, harita araçları
docs/         mimari, stratejiler, ölçümler, kararlar
```

## Belgeler

Belgeler İngilizcedir.

| Belge | İçerik |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Parçalar, durumlar, planlama turları ve hata durumları |
| [docs/strategies.md](docs/strategies.md) | Simüle günlerde ve kesin en iyi çözüme karşı stratejiler |
| [docs/benchmarks.md](docs/benchmarks.md) | Devralma, kesintiler, yük ve aramalar, komutlarıyla |
| [docs/adr/](docs/adr/) | Karar kayıtları |

## Katkı

Issue ve pull request'ler memnuniyetle karşılanır. Önce yukarıdaki testleri çalıştırın. API değişikliği yeni bir `docs/openapi.json` ve `web` içinde `pnpm api` ister; eksikse bir test bunu söyler. `main` dalındaki veritabanı geçişleri asla düzenlenmez.

## Lisans

Kod [MIT Lisansı](LICENSE) ile yayımlanmıştır. `geo/src/main/resources/maps` içindeki yol dosyası ve `web/src/map/ljubljana.map.json` haritası [OpenStreetMap](https://www.openstreetmap.org/copyright) verisinden üretilmiştir, © OpenStreetMap katkıcıları, ve [Open Database License 1.0](https://opendatacommons.org/licenses/odbl/1-0/) altındadır.
