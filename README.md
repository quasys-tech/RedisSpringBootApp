# Redis Enterprise & Spring Boot (Lettuce) Best Practices Reference Project

Bu proje, **Redis Enterprise** veritabanına bağlanacak kurumsal Spring Boot uygulamaları için resmi Redis ve Spring Data yönergelerine dayanan referans mimariyi ve **best practice** (en iyi pratik) konfigürasyonlarını içerir.

Müşterilerinize doğrudan sunabileceğiniz, üretime hazır (production-ready) bir şablondur.

---

## 📌 İçerilen Best Practice'ler ve Mimarisi

### 1. Lettuce Client & Bağlantı Yönetimi
* **Non-Blocking & Multiplexing**: Lettuce, Netty tabanlı olup tek bir TCP bağlantısı üzerinden komutları multiplex ederek asenkron/non-blocking şekilde yönetir (`shareNativeConnection = true`).
* **Connection Pooling (`commons-pool2`) varsayılan kapalı**:
  * Varsayılan `REDIS_POOL_ENABLED=false`: Lettuce'ın tek multiplexed bağlantısı kullanılır; normal komutlar için en hafif ve en hızlı yol budur.
  * Havuzu yalnızca bloklayan komutlar (`BLPOP`, `XREAD BLOCK`) veya `MULTI/EXEC` transaction'ları kullanıyorsanız açın (`REDIS_POOL_ENABLED=true`): bu komutlar paylaşılan bağlantıyı meşgul eder ve kendi bağlantılarına ihtiyaç duyar.
* **TCP Socket Optimizasyonu**:
  * TCP keepalive (idle 30 sn / interval 10 sn / count 3): Load balancer, OpenShift Ingress veya güvenlik duvarlarının boştaki bağlantıları sessizce sonlandırmasını engeller ve kopmuş bir bağlantıyı yaklaşık 60 sn içinde fark eder.
  * `TCP_USER_TIMEOUT` (30 sn): Onaylanmamış yazmaları sınırlar. Yalnızca Linux'ta Netty native epoll ile etkindir (container imajı glibc tabanlıdır); epoll yoksa (örn. macOS) açılışta bir kez `WARN` loglanır: `TCP_USER_TIMEOUT is inactive`.
  * JVM DNS önbelleği 0 sn: GSLB / Active-Active failover sonrası bir sonraki yeniden bağlanmada yeni IP kullanılır.
  * `tcpNoDelay(true)`: Nagle algoritmasını devre dışı bırakarak paket gecikmesini minimize eder.
  * `connectTimeout`: Bağlantı denemelerinde thread'lerin kilitlenmesini önler.
* **Resilience (Dayanıklılık)**:
  * `autoReconnect(true)`: Ağ kesintisi veya failover durumunda otomatik yeniden bağlanma.
  * `pingBeforeActivateConnection(true)`: Bağlantı aktifleştirilmeden önce PING ile canlılığını doğrular.
  * `REJECT_COMMANDS`: Bağlantı koptuğunda komutlar bellekte birikmez, hemen reddedilir; cache kaynaktan okur (fallback), `/api/health` hemen 503 döner.

### 2. TLS/SSL ve SNI (Server Name Indication) Desteği
OpenShift Container Platform (OCP) ve bulut ortamlarındaki Ingress/HAProxy router'lar üzerinden TLS ile Redis Enterprise'a bağlanırken:
* **`use-sni: true`**: İstemci, TLS ClientHello el sıkışması sırasında hedef sunucu adını (`SNIHostName`) iletir. OpenShift HAProxy Router'ın trafiği doğru Redis servisine yönlendirebilmesi için bu **zorunludur**.
* **`sni-server-name`**: Boş bırakıldığında otomatik olarak `host` adı kullanılır; özel Ingress tanımları için manuel de verilebilir.
* **Sertifika doğrulaması varsayılan olarak açıktır**: Sunucu sertifika zinciri ve hostname kontrol edilir (`FULL` modu).
* **CA sertifikası (`REDIS_SSL_CA_FILE`)**: Boş bırakılırsa zincir JVM varsayılan trust store'una göre doğrulanır. Dahili/kurumsal bir CA kullanılıyorsa:
  1. CA sertifikasını (PEM) `ocp/01-secret.yaml` içindeki `redis-demo-ca` Secret'ına `ca.crt` olarak koyun.
  2. Deployment bu Secret'ı `/etc/redis-tls` dizinine mount eder (`optional: true`, Secret yoksa pod yine başlar).
  3. ConfigMap'te `REDIS_SSL_CA_FILE=/etc/redis-tls/ca.crt` yapın. Dosya Spring SSL bundle'ı `redis` üzerinden yüklenir ve **yalnızca bu CA'ya güvenilir**.
* **`REDIS_SSL_VERIFY_HOSTNAME=false` (chain-only)**: Sunucu sertifikası Route hostname'ini içermiyorsa (Redis Enterprise route sertifikalarında sık görülür) kullanın. Sertifika zinciri yine doğrulanır, yalnızca hostname kontrolü atlanır.
* **`REDIS_SSL_DISABLE_PEER_VERIFY=true`**: Tüm sertifika kontrollerini kapatır. Yalnızca geçici test kurulumları içindir; her açılışta `WARN` loglanır: `Redis TLS peer verification is DISABLED: the connection is unverified.`
* **Aktif modu görmek için** açılış logundaki satıra bakın, örneğin: `Redis TLS verification mode: FULL (certificate chain and hostname), trust: PEM CA from SSL bundle 'redis'` (chain-only modunda `CHAIN_ONLY`, CA verilmediyse `trust: JVM default trust store`).

### 3. Redis Enterprise Endpoint & Cluster Desteği
Redis Enterprise veritabanları iki farklı mimaride çalışabilir:
1. **Single Endpoint (DMC Proxy - Standart)**: Redis Enterprise'ın çoklu iş parçacıklı koordinatör proxy'si (DMC) arkasındaki shard'ları şeffaf bir şekilde yönetir. İstemci tek bir endpoint (`host:port`) görür.
2. **OSS Cluster API**: Veritabanında OSS Cluster API aktifse istemci doğrudan shard topolojisini görür.
   * Bu modda **Cluster Topology Refresh** devrede olmalıdır:
     * `enableAllAdaptiveRefreshTriggers()`: `MOVED`, `ASK`, `PERSISTENT_RECONNECTS` olaylarında topolojiyi anında günceller.
     * `enablePeriodicRefresh(30s)`: Periyodik arka plan yenilemesi sağlar.
     * `dynamicRefreshSources(true)`: Kümedeki tüm düğümleri topoloji keşfinde kullanır.

**Hangi mod ne zaman?**
* `REDIS_CLUSTER_NODES` boşsa uygulama **tekil endpoint (proxy) modunda** çalışır ve açılışta `Single endpoint / Standalone proxy mode is configured.` loglar. Repodaki ConfigMap bu değeri boş bırakır.
* Cluster modu **yalnızca OpenShift cluster'ı içinde çalışan istemciler** ve **OSS Cluster API açık** veritabanları içindir.
* Route arkasında cluster modu çalışmaz: cluster topolojisi shard'ların dahili adreslerini döndürür, cluster dışındaki istemciler bu adreslere ulaşamaz ve Route trafiği yalnızca tekil endpoint'e iletir.

### 4. `spring.data.redis.database` Nedir? (Neden Enterprise'da Her Zaman 0 Olmalı?)
* **Klasik Standalone Redis'te (OSS)** 0-15 arası numaralandırılmış 16 mantıksal veritabanı bulunur (`SELECT 1` komutu).
* **Redis Cluster ve Redis Enterprise'da** mimari sharding üzerine kurulu olduğu için **çoklu veritabanı (multi-database) DESTEKLENMEZ**. `SELECT` komutu yasaktır.
* Redis Enterprise'da veri izolasyonu mantıksal DB numarasıyla değil, **gerçek bağımsız veritabanları oluşturularak** (ayrı RAM, ayrı persistence, ayrı port) veya **key prefix'leri** (`cache::`, `users::`) ile sağlanır.
* Bu yüzden `spring.data.redis.database` değeri **her zaman `0`** olarak kalmalıdır.

### 5. Spring Cache Abstraction Best Practices
* **Varsayılan ve Cache Bazlı TTL**: Belleğin sınırsız büyümesini ve OOM hatalarını engellemek için her cache grubu için TTL (`items`: 5dk, `users`: 10dk, `reports`: 1 saat) tanımlanmıştır.
* **Null Value Caching Koruması**: Cache penetration/pollution risklerine karşı null değerlerin varsayılanda önbelleğe alınması engellenmiştir.
* **Güvenli JSON Serileştirme**: Güvensiz ve okunaksız Java default serialization (`JdkSerializationRedisSerializer`) yerine `GenericJacksonJsonRedisSerializer` (Jackson 3, `java.time` desteği yerleşik) konfigüre edilmiştir. Redis'ten okunan JSON'daki tip bilgisi (`@class`) yalnızca `com.quasys.` paketlerindeki sınıflara izin verir; veritabanına yazabilen biri uygulamaya başka bir sınıf (JDK veya kütüphane sınıfı) oluşturtamaz.
* **Graceful Degradation (`CacheErrorHandler`)**: Redis geçici olarak erişilemez olduğunda veya failover sırasında HTTP 500 hatası vermek yerine hata loglanır ve sistem doğrudan veri tabanına / kaynak servise düşerek (fallback) çalışmaya kesintisiz devam eder.
* **Cache temizleme `SCAN` ile**: Bir cache'in tamamı temizlenirken anahtarlar 1000'lik `SCAN` partileriyle bulunup silinir; `KEYS` asla gönderilmez.

### 6. Pipelining Best Practice
* `executePipelined`: Toplu yazma/okuma işlemlerinde her komut için ayrı ağ gidiş-dönüşü (RTT) yapmak yerine komutları paketleyerek tek seferde iletir.

### 7. Yükseltme Notu (Eski Cache Kayıtları)
* Tipi `com.quasys` dışında olan eski cache değerleri okunurken **cache miss** sayılır: `WARN` loglanır, değer kaynaktan okunur ve kayıt güncel formatta otomatik olarak yeniden yazılır. Hiçbir şeyi flush etmeniz gerekmez.
* Pipeline demosunun yazdığı anahtarların TTL'i yoktur. Bunları elle silin: `<REDIS_KEY_PREFIX>pipelined:item:*` desenini `--scan` ile bulun ve `DEL` ile silin (uygulamanın bağlantı bayraklarıyla aynı). **`KEYS` komutunu kullanmayın**, tüm veritabanını bloklar.
  ```bash
  export REDISCLI_AUTH='<redis-password>'
  redis-cli --tls --sni redis.example.com -h redis.example.com -p 6379 --user <redis-username> \
    --scan --pattern '<REDIS_KEY_PREFIX>pipelined:item:*' \
    | xargs -n 100 redis-cli --tls --sni redis.example.com -h redis.example.com -p 6379 --user <redis-username> DEL
  ```

---

## 🚀 Projeyi Çalıştırma

### Gereksinimler
* Java 21 (build'in `java.version` değeri)
* Spring Boot 4.2.0 (Lettuce 7.8, Spring Data Redis 4.2, Jackson 3)
* Maven 3.9+

### Derleme (Build)
```bash
mvn clean compile
```

### Uygulamayı Başlatma
```bash
mvn spring-boot:run
```
veya paketleyip çalıştırmak için:
```bash
mvn package -DskipTests
java -jar target/redis-enterprise-demo-0.0.1-SNAPSHOT.jar
```

Uygulama varsayılan olarak `8080` portunda ayağa kalkar.

### Yönetim Portu (Actuator, 8081)
Actuator yalnızca özel yönetim portu `8081` üzerinde çalışır; Service ve Route bu portu dışarı açmaz, `8080` üzerinde actuator yoktur.

| Endpoint | Açıklama |
|---|---|
| `/actuator/health/liveness` | Liveness probe; Redis'e bağlı değildir |
| `/actuator/health/readiness` | Readiness probe; Redis'e bağlı değildir (Redis kapalıyken pod trafikte kalır) |
| `/actuator/health` | Tam sağlık durumu, Redis bileşenini de gösterir |
| `/actuator/metrics` | JVM, HTTP ve Lettuce metrikleri (`lettuce.command.completion`, `lettuce.command.firstresponse`) |

OpenShift'te erişmek için:
```bash
oc port-forward deploy/redis-demo 8081:8081
curl -s http://localhost:8081/actuator/health
```

### Testler
`mvn test` Redis veya ağ bağlantısı gerektirmez. Canlı Redis testleri yalnızca `REDIS_LIVE_TESTS=true` ve `REDIS_*` bağlantı değişkenleriyle çalışır; aksi halde atlanmış (skipped) görünür.

---

## ⚙️ Redis Enterprise Bağlantı Parametreleri

`application.yml` dosyasından veya ortam değişkenleri (Environment Variables) üzerinden konfigüre edilebilir:

| Parametre / Ortam Değişkeni | Açıklama | Varsayılan Değer |
|---|---|---|
| `REDIS_HOST` | Redis Enterprise Endpoint adresi (**zorunlu**; boşsa uygulama açılışta hata verir), örn. `redis.example.com` | Yok |
| `REDIS_PORT` | Redis Enterprise Port | `6379` |
| `REDIS_USERNAME` | Redis kullanıcısı (Redis ACL); boşsa `default` kullanıcı | Boş |
| `REDIS_PASSWORD` | Veritabanı şifresi (Secret'tan gelir; repoya asla gerçek değer yazmayın) | Boş (AUTH yok) |
| `REDIS_DATABASE` | Veritabanı indeksi (Enterprise için her zaman 0) | `0` |
| `REDIS_KEY_PREFIX` | Redis Enterprise ACL Multi-Tenancy / Namespace ön eki | `quasys:` |
| `REDIS_PROTOCOL` | Redis protokol sürümü (`RESP3` veya `RESP2`; kısıtlı ACL kullanıcıları için izinler aşağıda) | `RESP3` |
| `REDIS_POOL_ENABLED` | Bağlantı havuzu (Pooling); yalnızca `BLPOP`/`XREAD BLOCK` veya `MULTI/EXEC` için açın | `false` |
| `REDIS_SSL_ENABLED` | TLS/SSL bağlantısı (OpenShift route için varsayılan true) | `true` |
| `REDIS_SSL_USE_SNI` | TLS el sıkışmasında SNI (Server Name Indication) gönderimi | `true` |
| `REDIS_SSL_DISABLE_PEER_VERIFY` | Tüm sertifika kontrollerini kapatır (yalnızca geçici test; her açılışta WARN) | `false` |
| `REDIS_SSL_VERIFY_HOSTNAME` | Hostname kontrolü; `false` ise yalnızca sertifika zinciri doğrulanır (chain-only) | `true` |
| `REDIS_SSL_CA_FILE` | Sunucuyu imzalayan CA'nın PEM dosya yolu (örn. `/etc/redis-tls/ca.crt`); yalnızca bu CA'ya güvenilir | Boş (JVM trust store) |
| `REDIS_CLUSTER_NODES` | OSS Cluster API düğüm listesi (OpenShift içi için örn: host:port, dışarıdan erişim için boş bırakılır) | Boş (Proxy modu) |
| `REDIS_RECONNECT_DELAY_MAX` | Redis koptuğunda denemeler arasındaki maksimum bekleme tavanı | `30s` |
| `REDIS_KEEPALIVE_IDLE` | İlk keepalive sondasından önceki boşta kalma süresi | `30s` |
| `REDIS_KEEPALIVE_INTERVAL` | Keepalive sondaları arasındaki süre | `10s` |
| `REDIS_KEEPALIVE_COUNT` | Bağlantı kopmuş sayılmadan önceki yanıtsız sonda sayısı | `3` |
| `REDIS_TCP_USER_TIMEOUT` | Onaylanmamış yazmaların üst sınırı (yalnızca Linux native epoll) | `30s` |

---

## 🛡️ Redis Enterprise ACL & Multi-Tenancy (Key Prefix) Desteği

Redis Enterprise üzerinde tek bir veritabanını birden fazla takım veya mikroservis paylaştığında, **Redis 6+ ACL (Access Control Lists)** kuralları ile her kullanıcıya yalnızca kendi ön ekiyle başlayan anahtarlara erişim izni tanımlanır:

```text
user team_alpha on >password ~team_alpha:* +@all
user team_beta  on >password ~team_beta:*  +@all
```

**RESP3 için ACL izinleri:** Varsayılan protokol RESP3'tür. Lettuce bağlanırken `HELLO`, `PING` ve `CLIENT SETINFO` gönderir. Kısıtlı bir kullanıcının veri komutları ve key deseninin yanında `+hello`, `+ping` ve `+client|setinfo` (veya `+@connection` kategorisi) izinlerine de ihtiyacı vardır:

```text
user team_alpha on >password ~team_alpha:* +@read +@write +hello +ping +client|setinfo
```

Bu izinler verilemiyorsa `REDIS_PROTOCOL=RESP2` kullanın.

Bu projede geliştirilen şeffaf **Key Prefixing** mekanizması sayesinde:
1. **Spring Cache Abstraction (`@Cacheable`, `@CachePut`, `@CacheEvict`)**:
   * Ön ek `quasys:` olarak ayarlandığında `items` cache'i için üretilen anahtar formatı:  
     `quasys:items:1`, `quasys:items:2` olur.
   * Çift iki nokta (`::`) ortadan kaldırılarak RedisInsight ve GUI araçlarında boş klasör oluşması engellenmiştir (`quasys` $\rightarrow$ `items` $\rightarrow$ `1`).
2. **`RedisTemplate` Doğrudan İşlemleri**:
   * Özel `PrefixStringRedisSerializer` ile `redisTemplate.opsForValue().set("mykey", ...)` çağrıldığında arka planda `quasys:mykey` yazılır.
   * Okuma yapılırken ön ek otomatik olarak şeffaf biçimde soyulur.
3. **Konfigürasyon**:
   * `REDIS_KEY_PREFIX=""` verilirse ön ek devre dışı kalır ve standart anahtar yapısına dönülür.
   * `REDIS_KEY_PREFIX="myteam"` (iki nokta konulmasa dahi) otomatik olarak `myteam:` şeklinde normalize edilir.

---

## ⏱️ Zaman Aşımı, TTL ve Süre Parametreleri Özeti

Uygulamada yapılandırılmış tüm zaman aşımı ve periyot ayarları:

| Parametre | Süre | Görevi ve Best Practice Amacı |
|---|---|---|
| `cache.redis.time-to-live` | `600000ms` (10 dk) | **Varsayılan Cache Ömrü**: Verilerin bellekte sonsuza dek kalmasını ve bellek şişmesini (OOM) önler. |
| `cache-ttls.items` | `300s` (5 dk) | Ürün/Item verileri için özel TTL süresi. |
| `cache-ttls.users` | `600s` (10 dk) | Kullanıcı verileri için özel TTL süresi. |
| `cache-ttls.reports` | `3600s` (1 saat) | Rapor ve analitik veriler için uzun ömürlü TTL süresi. |
| `data.redis.timeout` | `5000ms` (5 sn) | **Komut Yanıt Timeout'u**: Yanıt gelmediğinde thread kilitlenmesini (Thread Starvation) önler. |
| `data.redis.connect-timeout` | `5000ms` (5 sn) | **TCP/TLS Bağlantı Timeout'u**: İlk el sıkışma için maksimum bekleme süresi. |
| `lettuce.shutdown-timeout` | `2000ms` (2 sn) | **Graceful Shutdown**: Uygulama kapanırken hatta devam eden isteklerin bitmesini bekleme süresi. |
| `pool.max-wait` | `3000ms` (3 sn) | **Havuz Bekleme Süresi**: Tüm bağlantılar doluysa boşta bağlantı bekleme üst sınırı. |
| `pool.time-between-eviction-runs` | `30000ms` (30 sn) | **Havuz Temizleme Periyodu**: Atıl ve bayat bağlantıları kontrol edip temizleme sıklığı. |
| `reconnect-delay-max` | `30s` | **Yeniden Bağlanma Tavanı**: Redis koptuğunda arka plan denemeleri arasındaki maksimum bekleme tavanı. |
| `topology-refresh.periodic-refresh-interval` | `30s` | **Cluster Topoloji Yenileme**: OSS Cluster modunda küme haritasını periyodik güncelleme sıklığı. |

---

## 📡 Test ve Doğrulama Uç Noktaları (REST API)

| Metot | Endpoint | Açıklama |
|---|---|---|
| `GET` | `/api/health` | Redis bağlantısını `PING` atarak test eder |
| `GET` | `/api/info` | Aktif Lettuce, Pooling (`poolingEnabled`), Key Prefix, TLS/SNI ve DB parametrelerini döner |
| `GET` | `/api/items/{id}` | `@Cacheable` testi (İlk çağrı ~1 sn simüle DB, sonrakiler sub-ms Redis cache) |
| `PUT` | `/api/items/{id}` | `@CachePut` testi (DB ve cache güncelleme) |
| `DELETE` | `/api/items/{id}` | `@CacheEvict` testi (DB ve cache kaydını silme) |
| `POST` | `/api/items/pipeline-demo?count=50` | `executePipelined` toplu yazma testi |
| `POST` | `/api/pool/test-concurrency?threads=20&totalRequests=100` | Havuz üzerinden çoklu iş parçacıklı (multi-threaded) eşzamanlı yük testi |
| `GET` | `/api/cluster/topology` | Canlı Redis OSS Cluster topolojisini (Shard'lar, IP/Port'lar, Master/Replica ve Hash Slot aralıkları) inceler |

---

## 📖 Uygulamanın Çalışma Mantığı ve Endpoint Rehberi (Developer Guide)

Bu bölüm, projeyi inceleyen veya üzerinde geliştirme yapacak mühendislerin uygulamanın iç mimarisini ve uç noktalarını (endpoints) kolayca anlaması için hazırlanmıştır.

```
                  ┌────────────────────────────────────────────────────────┐
                  │                 Spring Boot Application                │
                  │                                                        │
                  │   [ RedisDemoController ]                              │
                  │        │                │                              │
                  │        ▼                ▼                              │
                  │  [ ItemService ]   [ RedisTemplate ]                   │
                  │   (@Cacheable)    (PrefixSerializer)                   │
                  │        │                │                              │
                  │        ▼                ▼                              │
                  │   [ LettuceConnectionFactory ]                         │
                  │        │ (tek multiplexed bağlantı;                    │
                  │        │  pool varsayılan kapalı)                      │
                  │        ▼                                               │
                  │   [ Lettuce Driver (Netty I/O) ]                       │
                  └────────┬───────────────────────────────────────────────┘
                           │ TLS / SSL + SNI (Port 6379)
                           ▼
                  ┌────────────────────────────────────────────────────────┐
                  │      OpenShift Router / Ingress (Public Host)          │
                  │      redis.example.com                                 │
                  └────────┬───────────────────────────────────────────────┘
                           │ Tünel / Dahili Köprü
                           ▼
                  ┌────────────────────────────────────────────────────────┐
                  │          Redis Enterprise DMC Proxy Pod                │
                  │     (Kullanıcı: <redis-username>, ACL: ~quasys:*)      │
                  └────────┬───────────────────────────────────────────────┘
                           │ Dahili Pod Yönlendirmesi
                           ▼
                  ┌────────────────────────────────────────────────────────┐
                  │               Redis Shard Pod (Port 12021)             │
                  │            [ quasys:items:1 ] [ quasys:items:2 ]       │
                  └────────────────────────────────────────────────────────┘
```

---

### 1. Uygulama Nasıl Başlar ve Nasıl Çalışır?

1. **Uygulama Başlangıcı (`RedisEnterpriseApplication`):**
   * Spring Boot ayağa kalkarken `application.yml` dosyasındaki `spring.data.redis.*` bloğunu okur.
   * [`RedisConfigurationProperties.java`](src/main/java/com/quasys/redis/config/RedisConfigurationProperties.java) sınıfı tip-güvenli (type-safe) olarak bu değerleri bağlar.

2. **Lettuce İstemcisi ve Soket Yapılandırması (`RedisConfiguration`):**
   * Netty tabanlı düşük seviye TCP ayarları (`keepAlive: true`, `tcpNoDelay: true`, `connectTimeout: 5s`) devreye alınır.
   * OpenShift Router'ı için zorunlu olan **TLS ve SNI (`SNIHostName`)** konfigüre edilir.
   * **RESP3** (varsayılan) veya **RESP2** protokol anlaşması yapılır.
   * TLS sertifika doğrulama modu (`FULL`, `CHAIN_ONLY` veya `NONE`) belirlenip loglanır.
   * Ağ kopmalarına karşı **Exponential Backoff (`reconnectDelay: 100ms - 30s`)** stratejisi yüklenir.

3. **Bağlantı Havuzu (Connection Pooling):**
   * Varsayılan olarak havuz kapalıdır (`REDIS_POOL_ENABLED=false`): tüm komutlar tek bir multiplexed bağlantıyı paylaşır.
   * `REDIS_POOL_ENABLED=true` yapılırsa `commons-pool2` ile en fazla 16 bağlantılık bir havuz (`GenericObjectPool`) kurulur; bu yalnızca `BLPOP`/`XREAD BLOCK` gibi bloklayan komutlar ve `MULTI/EXEC` transaction'ları için gereklidir.

4. **Multi-Tenancy & Key Prefixleme (`PrefixStringRedisSerializer`):**
   * Redis Enterprise ACL kısıtlamasına (`~quasys:*`) tam uyum için tüm önbellek ve `RedisTemplate` komutlarına otomatik olarak `quasys:` ön eki takılır.

5. **Graceful Degradation (`CacheErrorHandler`):**
   * Eğer Redis geçici olarak kesilirse veya failover olursa, Spring Cache hataları loglar (`WARN`) ve uygulamanın çökmesini engelleyerek sorguyu sessizce veritabanına devreder (fallback).

---

### 2. Endpoint'lerin Detaylı İncelemesi ve Kullanımı

---

#### 🟢 1. Canlılık ve Sağlık Kontrolü: `GET /api/health`

* **Amacı:** Redis Enterprise bağlantısının sağlıklı ve ayakta olduğunu doğrular.
* **Nasıl Çalışır?** Redis'e hafif bir `PING` komutu gönderir, ağ gidiş-dönüş süresini (`latencyMs`) hesaplar. Eğer Redis koptuysa veya ACL/şifre hatası varsa HTTP 503 döner ve **gerçek kök nedeni (`rootCause`)** ekranda gösterir.

**Örnek İstek:**
```bash
curl -s http://localhost:8080/api/health
```

**Başarılı Yanıt (HTTP 200):**
```json
{
  "status": "UP",
  "redisPing": "PONG",
  "latencyMs": 18,
  "timestamp": "2026-10-11T17:30:00",
  "message": "Connected successfully to Redis Enterprise!"
}
```

---

#### ℹ️ 2. Çalışma Anı ve Konfigürasyon Teşhisi: `GET /api/info`

* **Amacı:** Uygulamanın o an hangi Redis hostuna, hangi sürücüyle, hangi havuz limitleriyle ve hangi prefix ile bağlı olduğunu tek bir ekranda raporlar.

**Örnek İstek:**
```bash
curl -s http://localhost:8080/api/info
```

**Başarılı Yanıt (HTTP 200):**
```json
{
  "connection": {
    "host": "redis.example.com",
    "port": 6379,
    "username": "<redis-username>",
    "databaseIndex": 0,
    "keyPrefix": "quasys:",
    "timeout": "PT5S"
  },
  "client": {
    "driver": "Lettuce (Netty-based reactive driver)",
    "poolingEnabled": false,
    "shareNativeConnection": true,
    "protocol": "RESP3",
    "autoReconnect": true
  },
  "socketTuning": {
    "keepAlive": true,
    "tcpNoDelay": true,
    "connectTimeout": "PT5S"
  },
  "sslTls": {
    "enabled": true,
    "useSni": true,
    "disablePeerVerification": false
  },
  "cacheTtlsSeconds": {
    "items": 300,
    "users": 600,
    "reports": 3600
  }
}
```

---

#### ⚡ 3. Cache-Aside Okuma Testi: `GET /api/items/{id}`

* **Amacı:** Spring `@Cacheable` anotasyonunun çalışma mekanizmasını ve Redis önbellek performansını gösterir.
* **Nasıl Çalışır?**
  * **1. Çağrı (Cache Miss):** Veri Redis'te yoktur. `ItemService`, yapay olarak 1000 ms bekletilen yavaş veritabanı simülasyonuna gider. DB'den veriyi alır ve Redis'e `quasys:items:1` adıyla JSON olarak kaydeder.
    * *Süre:* **~1020 ms** (Konsol logu: `[DB ACCESS] Fetching item 1 from database...`)
  * **2. Çağrı (Cache Hit):** Veri artık Redis'tedir. DB metodu **hiç çalıştırılmaz**, veri doğrudan Redis RAM'inden döner.
    * *Süre:* **< 5 ms!** (Konsol logunda DB erişimi görülmez).

**Örnek İstek:**
```bash
# İlk çağrı (Cache Miss -> Yavaş)
curl -s http://localhost:8080/api/items/1

# İkinci çağrı (Cache Hit -> Anında)
curl -s http://localhost:8080/api/items/1
```

**Dönen Yanıt (HTTP 200):**
```json
{
  "id": "1",
  "name": "Enterprise SSD",
  "category": "Hardware",
  "price": 299.99,
  "createdAt": "2026-10-11T17:00:00"
}
```

> **Redis'te Ne Oluşur?**  
> RedisInsight'ta `quasys` $\rightarrow$ `items` $\rightarrow$ `1` şeklinde temiz bir hiyerarşide saklanır. Boş klasör (`::`) oluşmaz.

---

#### ✏️ 4. Cache Güncelleme Testi: `PUT /api/items/{id}`

* **Amacı:** Spring `@CachePut` anotasyonunu test eder.
* **Nasıl Çalışır?** Nesneyi veritabanında güncellerken aynı anda Redis önbelleğindeki kaydı da güncel veriyle ezer. Bir sonraki `GET` çağrısı anında güncel veriyi önbellekten okur.

**Örnek İstek:**
```bash
curl -X PUT http://localhost:8080/api/items/1 \
  -H "Content-Type: application/json" \
  -d '{"name": "Enterprise NVMe SSD Gen5", "category": "Hardware", "price": 499.99}'
```

---

#### 🗑️ 5. Cache Temizleme Testi: `DELETE /api/items/{id}`

* **Amacı:** Spring `@CacheEvict` anotasyonunu test eder.
* **Nasıl Çalışır?** Kaydı veritabanından siler ve Redis'teki `quasys:items:1` anahtarını bellekten yok eder (invalidation). Sonrasında yapılacak bir `GET` çağrısı tekrar veritabanına gitmek zorunda kalır.

**Örnek İstek:**
```bash
curl -X DELETE http://localhost:8080/api/items/1
```

---

#### 🚀 6. Toplu Yazma ve Pipelining Testi: `POST /api/items/pipeline-demo?count={N}`

* **Amacı:** Ağdaki gidiş-dönüş sürelerini (Round Trip Time - RTT) sıfırlayan **Redis Pipelining** tekniğini gösterir.
* **Nasıl Çalışır?** Verilen adet kadar (`count`) nesneyi tek tek ağ üzerinden göndermek yerine, `redisTemplate.executePipelined()` ile tek bir TCP soket tamponunda paketleyip Redis'e fırlatır.

**Örnek İstek:**
```bash
curl -X POST "http://localhost:8080/api/items/pipeline-demo?count=500"
```

**Dönen Yanıt (HTTP 200):**
```json
{
  "itemsProcessed": 500,
  "elapsedMs": 34,
  "pipelineResultsCount": 500,
  "message": "Successfully executed pipelined batch write to Redis."
}
```
*(500 adet nesnenin TLS üzerinden Redis Enterprise'a yazılması sadece ~34 ms sürer).*

---

#### 🧪 7. Connection Pool Eşzamanlı Yük Testi: `POST /api/pool/test-concurrency`

* **Amacı:** Apache Commons Pool 2 bağlantı havuzunun eşzamanlı çoklu thread altında sorunsuz çalıştığını kanıtlar.
* **Nasıl Çalışır?** Java `ExecutorService` ile örneğin **20 paralel iş parçacığı (threads)** açar ve havuzdan ödünç alınan bağlantılarla aynı anda **100 adet işlem** (`SET` + `GET`) koşturur. İşlem bitince bağlantıların havuza sağlıklı iade edildiğini ve hata sayısının 0 olduğunu raporlar.

**Örnek İstek:**
```bash
curl -X POST "http://localhost:8080/api/pool/test-concurrency?threads=20&totalRequests=100"
```

**Dönen Yanıt (HTTP 200):**
```json
{
  "threads": 20,
  "totalRequests": 100,
  "successCount": 100,
  "errorCount": 0,
  "totalElapsedMs": 240,
  "avgLatencyPerRequestMs": 2.4,
  "message": "Concurrent pool load test completed successfully."
}
```

---

#### 🌐 8. Canlı Cluster Topolojisi İnceleme: `GET /api/cluster/topology`

* **Amacı:** Redis Enterprise kümesindeki shard'ları, rollerini (Master/Replica), OpenShift pod adreslerini ve sorumlu oldukları Hash Slot aralıklarını okunaklı JSON olarak inceler.
* **Nasıl Çalışır?** Redis'e `CLUSTER NODES` komutunu gönderir ve yanıtı parse eder.

**Örnek İstek:**
```bash
curl -s http://localhost:8080/api/cluster/topology
```

**Dönen Yanıt (HTTP 200):**
```json
{
  "clusterModeConfigured": false,
  "nodesCount": 1,
  "nodes": [
    {
      "nodeId": "2",
      "address": "10.131.4.91:12021",
      "flags": "myself,master",
      "masterId": null,
      "linkState": "connected",
      "servedSlots": [
        "0-16383"
      ]
    }
  ],
  "rawOutput": "2 10.131.4.91:12021 myself,master - 0 0 0 connected 0-16383\n"
}
```
*(Bu çıktı; kümenin 1 adet master shard'dan oluştuğunu, OpenShift içindeki pod adresinin `10.131.4.91:12021` olduğunu ve tüm `0-16383` slotlarının bu shard üzerinde olduğunu açıkça gösterir).*
