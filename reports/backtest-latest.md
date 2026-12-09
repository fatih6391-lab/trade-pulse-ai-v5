# Trade Pulse AI — Backtest Raporu

Tarih: 2026-12-09 18:21 UTC · Borsa: OKX · Coinler: 10

Kurallar: canlı tarayıcıyla birebir aynı puanlama ve sonuç motoru. Gelecek veri kullanılmaz. Her işlemde komisyon + spread + kayma düşülür (R cinsinden). Aynı coin/periyotta aynı anda tek pozisyon. Pozisyon en fazla 48 mum açık kalır, sonra kapanır. Verinin ilk %70'i "eğitim", son %30'u "test" (görülmemiş dönem).

**Nasıl okunur:** "Ort. net R" > 0 ise sistem masraflar düşüldükten sonra kazandırıyor demektir. Asıl bakılacak satır **Test** satırıdır; eğitimde iyi testte kötüyse sistem geçmişe ezber yapıyordur.

## 15m periyodu (120 gün)

### BTC eğilim filtresi açık (canlıdaki ayar), eşik 70+

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 3982 | 34.9% | -0.508 | -2024.8 | 0.43 | 2028.0 |
| Eğitim | 2858 | 33.1% | -0.580 | -1657.7 | 0.39 | 1657.7 |
| **Test** | 1124 | 39.5% | -0.327 | -367.1 | 0.58 | 380.6 |

### Filtre kapalı (karşılaştırma)

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 5251 | 33.0% | -0.552 | -2897.4 | 0.40 | 2901.9 |
| **Test** | 1576 | 35.2% | -0.418 | -659.0 | 0.49 | 663.5 |

### Puan eşiğine göre (filtre açık)

| Puan aralığı | İşlem | Kazanma | Ort. net R |
|---|---|---|---|
| 70-74 | 1522 | 30.7% | -0.653 |
| 75-79 | 1181 | 35.2% | -0.492 |
| 80-84 | 740 | 37.7% | -0.415 |
| 85-89 | 391 | 41.4% | -0.316 |
| 90-100 | 148 | 45.3% | -0.125 |

### Puan bileşenleri işe yarıyor mu? (filtre açık)

Bileşen puanı yüksek olan işlemlerin ortalama R'si, düşük olanlarınkiyle karşılaştırılır. **Fark** pozitifse bileşen işe yarıyor, sıfıra yakın veya negatifse yaramıyor.

| Bileşen | Eşik | Yüksek (adet / ort R) | Düşük (adet / ort R) | Fark |
|---|---|---|---|---|
| Trend (EMA dizilimi) | ≥22/25 | 2259 / -0.394 | 1723 / -0.659 | 0.265 |
| Momentum | ≥18/20 | 2647 / -0.564 | 1335 / -0.398 | -0.166 |
| Hacim | ≥13/15 | 2209 / -0.505 | 1773 / -0.513 | 0.008 |
| RSI + MACD | ≥13/15 | 2267 / -0.513 | 1715 / -0.502 | -0.012 |
| Destek/Direnç | ≥9/15 | 3197 / -0.511 | 785 / -0.499 | -0.012 |
| Üst periyot onayı | ≥10/10 | 2957 / -0.477 | 1025 / -0.599 | 0.122 |

### Coin bazında (filtre açık)

| Coin | İşlem | Kazanma | Ort. net R | Test ort. R |
|---|---|---|---|---|
| BTC/USDT | 490 | 32.9% | -0.717 | -0.362 |
| ETH/USDT | 394 | 33.0% | -0.600 | -0.419 |
| SOL/USDT | 387 | 33.9% | -0.519 | -0.227 |
| XRP/USDT | 369 | 36.3% | -0.458 | -0.374 |
| DOGE/USDT | 367 | 35.1% | -0.453 | -0.303 |
| ADA/USDT | 412 | 37.1% | -0.366 | -0.333 |
| LINK/USDT | 377 | 36.3% | -0.380 | -0.147 |
| AVAX/USDT | 410 | 35.9% | -0.410 | -0.447 |
| LTC/USDT | 388 | 37.6% | -0.420 | -0.231 |
| BNB/USDT | 388 | 31.7% | -0.711 | -0.381 |

## 1h periyodu (365 gün)

### BTC eğilim filtresi açık (canlıdaki ayar), eşik 70+

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 3386 | 36.6% | -0.244 | -825.3 | 0.66 | 854.0 |
| Eğitim | 2374 | 35.0% | -0.296 | -703.8 | 0.60 | 767.0 |
| **Test** | 1012 | 40.1% | -0.120 | -121.5 | 0.81 | 150.2 |

### Filtre kapalı (karşılaştırma)

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 4002 | 34.8% | -0.287 | -1147.1 | 0.61 | 1158.3 |
| **Test** | 1201 | 35.8% | -0.226 | -271.3 | 0.68 | 282.5 |

### Puan eşiğine göre (filtre açık)

| Puan aralığı | İşlem | Kazanma | Ort. net R |
|---|---|---|---|
| 70-74 | 1220 | 37.5% | -0.245 |
| 75-79 | 1058 | 36.8% | -0.225 |
| 80-84 | 580 | 32.9% | -0.304 |
| 85-89 | 357 | 36.7% | -0.236 |
| 90-100 | 171 | 40.4% | -0.159 |

### Puan bileşenleri işe yarıyor mu? (filtre açık)

Bileşen puanı yüksek olan işlemlerin ortalama R'si, düşük olanlarınkiyle karşılaştırılır. **Fark** pozitifse bileşen işe yarıyor, sıfıra yakın veya negatifse yaramıyor.

| Bileşen | Eşik | Yüksek (adet / ort R) | Düşük (adet / ort R) | Fark |
|---|---|---|---|---|
| Trend (EMA dizilimi) | ≥22/25 | 1995 / -0.223 | 1391 / -0.274 | 0.051 |
| Momentum | ≥18/20 | 2055 / -0.294 | 1331 / -0.166 | -0.128 |
| Hacim | ≥13/15 | 1902 / -0.229 | 1484 / -0.262 | 0.033 |
| RSI + MACD | ≥13/15 | 1859 / -0.246 | 1527 / -0.240 | -0.006 |
| Destek/Direnç | ≥9/15 | 2736 / -0.261 | 650 / -0.173 | -0.088 |
| Üst periyot onayı | ≥10/10 | 2639 / -0.269 | 747 / -0.156 | -0.112 |

### Coin bazında (filtre açık)

| Coin | İşlem | Kazanma | Ort. net R | Test ort. R |
|---|---|---|---|---|
| BTC/USDT | 402 | 34.6% | -0.373 | -0.315 |
| ETH/USDT | 339 | 37.2% | -0.261 | -0.232 |
| SOL/USDT | 333 | 41.7% | -0.119 | 0.017 |
| XRP/USDT | 337 | 34.7% | -0.243 | -0.184 |
| DOGE/USDT | 319 | 41.1% | -0.137 | -0.118 |
| ADA/USDT | 332 | 34.0% | -0.197 | -0.040 |
| LINK/USDT | 330 | 38.8% | -0.166 | -0.067 |
| AVAX/USDT | 325 | 33.5% | -0.271 | -0.069 |
| LTC/USDT | 345 | 33.9% | -0.329 | -0.028 |
| BNB/USDT | 324 | 36.7% | -0.307 | -0.126 |

## 4h periyodu (730 gün)

### BTC eğilim filtresi açık (canlıdaki ayar), eşik 70+

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 1779 | 39.5% | -0.016 | -28.5 | 0.97 | 125.6 |
| Eğitim | 1220 | 38.4% | -0.045 | -55.2 | 0.92 | 98.7 |
| **Test** | 559 | 42.0% | 0.048 | 26.6 | 1.08 | 75.5 |

### Filtre kapalı (karşılaştırma)

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 1921 | 38.7% | -0.041 | -78.3 | 0.93 | 140.3 |
| **Test** | 575 | 42.3% | 0.043 | 24.6 | 1.07 | 65.8 |

### Puan eşiğine göre (filtre açık)

| Puan aralığı | İşlem | Kazanma | Ort. net R |
|---|---|---|---|
| 70-74 | 621 | 40.7% | 0.022 |
| 75-79 | 575 | 38.4% | -0.038 |
| 80-84 | 367 | 39.2% | -0.030 |
| 85-89 | 160 | 41.9% | 0.028 |
| 90-100 | 56 | 32.1% | -0.245 |

### Puan bileşenleri işe yarıyor mu? (filtre açık)

Bileşen puanı yüksek olan işlemlerin ortalama R'si, düşük olanlarınkiyle karşılaştırılır. **Fark** pozitifse bileşen işe yarıyor, sıfıra yakın veya negatifse yaramıyor.

| Bileşen | Eşik | Yüksek (adet / ort R) | Düşük (adet / ort R) | Fark |
|---|---|---|---|---|
| Trend (EMA dizilimi) | ≥22/25 | 1073 / 0.040 | 706 / -0.102 | 0.142 |
| Momentum | ≥18/20 | 962 / -0.030 | 817 / 0.001 | -0.031 |
| Hacim | ≥13/15 | 968 / -0.041 | 811 / 0.014 | -0.055 |
| RSI + MACD | ≥13/15 | 917 / -0.043 | 862 / 0.013 | -0.056 |
| Destek/Direnç | ≥9/15 | 1376 / -0.046 | 403 / 0.086 | -0.131 |
| Üst periyot onayı | ≥10/10 | 1376 / 0.002 | 403 / -0.078 | 0.080 |

### Coin bazında (filtre açık)

| Coin | İşlem | Kazanma | Ort. net R | Test ort. R |
|---|---|---|---|---|
| BTC/USDT | 207 | 38.2% | -0.152 | -0.183 |
| ETH/USDT | 176 | 40.9% | 0.062 | 0.322 |
| SOL/USDT | 173 | 42.2% | 0.095 | 0.123 |
| XRP/USDT | 174 | 40.2% | 0.014 | 0.075 |
| DOGE/USDT | 173 | 43.4% | 0.087 | 0.178 |
| ADA/USDT | 161 | 42.2% | 0.086 | 0.267 |
| LINK/USDT | 184 | 35.9% | -0.072 | -0.033 |
| AVAX/USDT | 173 | 35.8% | -0.065 | 0.060 |
| LTC/USDT | 174 | 39.1% | -0.062 | 0.208 |
| BNB/USDT | 184 | 38.0% | -0.111 | -0.356 |
