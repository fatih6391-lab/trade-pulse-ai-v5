# Trade Pulse AI — Backtest Raporu

Tarih: 2026-12-04 17:40 UTC · Borsa: OKX · Coinler: 10

Kurallar: canlı tarayıcıyla birebir aynı puanlama ve sonuç motoru. Gelecek veri kullanılmaz. Her işlemde komisyon + spread + kayma düşülür (R cinsinden). Aynı coin/periyotta aynı anda tek pozisyon. Pozisyon en fazla 48 mum açık kalır, sonra kapanır. Verinin ilk %70'i "eğitim", son %30'u "test" (görülmemiş dönem).

**Nasıl okunur:** "Ort. net R" > 0 ise sistem masraflar düşüldükten sonra kazandırıyor demektir. Asıl bakılacak satır **Test** satırıdır; eğitimde iyi testte kötüyse sistem geçmişe ezber yapıyordur.

## 15m periyodu (120 gün)

### BTC eğilim filtresi açık (canlıdaki ayar), eşik 70+

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 3975 | 34.3% | -0.539 | -2141.6 | 0.41 | 2170.4 |
| Eğitim | 2817 | 32.6% | -0.603 | -1699.9 | 0.37 | 1699.9 |
| **Test** | 1158 | 38.6% | -0.382 | -441.7 | 0.54 | 490.7 |

### Filtre kapalı (karşılaştırma)

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 5244 | 32.5% | -0.583 | -3054.4 | 0.38 | 3075.5 |
| **Test** | 1578 | 33.7% | -0.489 | -772.4 | 0.44 | 810.2 |

### Puan eşiğine göre (filtre açık)

| Puan aralığı | İşlem | Kazanma | Ort. net R |
|---|---|---|---|
| 70-74 | 1540 | 30.2% | -0.682 |
| 75-79 | 1168 | 34.8% | -0.515 |
| 80-84 | 735 | 37.1% | -0.451 |
| 85-89 | 384 | 40.4% | -0.354 |
| 90-100 | 148 | 44.6% | -0.147 |

### Puan bileşenleri işe yarıyor mu? (filtre açık)

Bileşen puanı yüksek olan işlemlerin ortalama R'si, düşük olanlarınkiyle karşılaştırılır. **Fark** pozitifse bileşen işe yarıyor, sıfıra yakın veya negatifse yaramıyor.

| Bileşen | Eşik | Yüksek (adet / ort R) | Düşük (adet / ort R) | Fark |
|---|---|---|---|---|
| Trend (EMA dizilimi) | ≥22/25 | 2251 / -0.434 | 1724 / -0.676 | 0.242 |
| Momentum | ≥18/20 | 2658 / -0.589 | 1317 / -0.438 | -0.150 |
| Hacim | ≥13/15 | 2199 / -0.533 | 1776 / -0.545 | 0.012 |
| RSI + MACD | ≥13/15 | 2278 / -0.546 | 1697 / -0.530 | -0.016 |
| Destek/Direnç | ≥9/15 | 3188 / -0.541 | 787 / -0.530 | -0.011 |
| Üst periyot onayı | ≥10/10 | 2923 / -0.508 | 1052 / -0.624 | 0.116 |

### Coin bazında (filtre açık)

| Coin | İşlem | Kazanma | Ort. net R | Test ort. R |
|---|---|---|---|---|
| BTC/USDT | 491 | 31.4% | -0.783 | -0.471 |
| ETH/USDT | 393 | 31.6% | -0.657 | -0.537 |
| SOL/USDT | 388 | 33.3% | -0.548 | -0.212 |
| XRP/USDT | 371 | 36.4% | -0.477 | -0.491 |
| DOGE/USDT | 369 | 35.0% | -0.462 | -0.340 |
| ADA/USDT | 407 | 37.4% | -0.369 | -0.439 |
| LINK/USDT | 375 | 35.7% | -0.414 | -0.159 |
| AVAX/USDT | 409 | 35.0% | -0.435 | -0.423 |
| LTC/USDT | 391 | 36.8% | -0.454 | -0.281 |
| BNB/USDT | 381 | 31.8% | -0.729 | -0.401 |

## 1h periyodu (365 gün)

### BTC eğilim filtresi açık (canlıdaki ayar), eşik 70+

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 3390 | 37.0% | -0.239 | -808.8 | 0.67 | 858.4 |
| Eğitim | 2345 | 34.7% | -0.314 | -736.1 | 0.58 | 759.9 |
| **Test** | 1045 | 42.1% | -0.070 | -72.7 | 0.89 | 153.0 |

### Filtre kapalı (karşılaştırma)

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 4009 | 35.1% | -0.282 | -1132.1 | 0.61 | 1167.1 |
| **Test** | 1241 | 37.4% | -0.189 | -234.4 | 0.73 | 285.3 |

### Puan eşiğine göre (filtre açık)

| Puan aralığı | İşlem | Kazanma | Ort. net R |
|---|---|---|---|
| 70-74 | 1214 | 38.1% | -0.236 |
| 75-79 | 1058 | 36.9% | -0.228 |
| 80-84 | 579 | 33.3% | -0.304 |
| 85-89 | 366 | 37.4% | -0.218 |
| 90-100 | 173 | 41.0% | -0.144 |

### Puan bileşenleri işe yarıyor mu? (filtre açık)

Bileşen puanı yüksek olan işlemlerin ortalama R'si, düşük olanlarınkiyle karşılaştırılır. **Fark** pozitifse bileşen işe yarıyor, sıfıra yakın veya negatifse yaramıyor.

| Bileşen | Eşik | Yüksek (adet / ort R) | Düşük (adet / ort R) | Fark |
|---|---|---|---|---|
| Trend (EMA dizilimi) | ≥22/25 | 2003 / -0.230 | 1387 / -0.251 | 0.022 |
| Momentum | ≥18/20 | 2060 / -0.283 | 1330 / -0.170 | -0.114 |
| Hacim | ≥13/15 | 1902 / -0.217 | 1488 / -0.266 | 0.050 |
| RSI + MACD | ≥13/15 | 1864 / -0.237 | 1526 / -0.240 | 0.003 |
| Destek/Direnç | ≥9/15 | 2737 / -0.251 | 653 / -0.186 | -0.065 |
| Üst periyot onayı | ≥10/10 | 2640 / -0.263 | 750 / -0.154 | -0.109 |

### Coin bazında (filtre açık)

| Coin | İşlem | Kazanma | Ort. net R | Test ort. R |
|---|---|---|---|---|
| BTC/USDT | 404 | 34.9% | -0.373 | -0.259 |
| ETH/USDT | 336 | 37.5% | -0.257 | -0.177 |
| SOL/USDT | 337 | 41.5% | -0.126 | 0.099 |
| XRP/USDT | 337 | 35.6% | -0.225 | -0.113 |
| DOGE/USDT | 321 | 41.7% | -0.120 | -0.085 |
| ADA/USDT | 332 | 34.3% | -0.193 | 0.017 |
| LINK/USDT | 332 | 38.3% | -0.178 | -0.078 |
| AVAX/USDT | 325 | 34.5% | -0.252 | -0.002 |
| LTC/USDT | 342 | 35.1% | -0.310 | 0.061 |
| BNB/USDT | 324 | 36.7% | -0.322 | -0.111 |

## 4h periyodu (730 gün)

### BTC eğilim filtresi açık (canlıdaki ayar), eşik 70+

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 1765 | 39.3% | -0.021 | -37.8 | 0.96 | 125.6 |
| Eğitim | 1198 | 38.2% | -0.044 | -52.6 | 0.93 | 88.3 |
| **Test** | 567 | 41.6% | 0.026 | 14.8 | 1.04 | 75.5 |

### Filtre kapalı (karşılaştırma)

| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |
|---|---|---|---|---|---|---|
| Tümü | 1903 | 38.6% | -0.046 | -86.7 | 0.93 | 139.3 |
| **Test** | 573 | 42.4% | 0.037 | 21.5 | 1.06 | 65.8 |

### Puan eşiğine göre (filtre açık)

| Puan aralığı | İşlem | Kazanma | Ort. net R |
|---|---|---|---|
| 70-74 | 620 | 40.5% | 0.016 |
| 75-79 | 576 | 38.7% | -0.034 |
| 80-84 | 361 | 39.6% | -0.011 |
| 85-89 | 154 | 40.9% | -0.017 |
| 90-100 | 54 | 25.9% | -0.409 |

### Puan bileşenleri işe yarıyor mu? (filtre açık)

Bileşen puanı yüksek olan işlemlerin ortalama R'si, düşük olanlarınkiyle karşılaştırılır. **Fark** pozitifse bileşen işe yarıyor, sıfıra yakın veya negatifse yaramıyor.

| Bileşen | Eşik | Yüksek (adet / ort R) | Düşük (adet / ort R) | Fark |
|---|---|---|---|---|
| Trend (EMA dizilimi) | ≥22/25 | 1053 / 0.035 | 712 / -0.105 | 0.141 |
| Momentum | ≥18/20 | 956 / -0.043 | 809 / 0.004 | -0.046 |
| Hacim | ≥13/15 | 954 / -0.054 | 811 / 0.017 | -0.072 |
| RSI + MACD | ≥13/15 | 917 / -0.057 | 848 / 0.017 | -0.074 |
| Destek/Direnç | ≥9/15 | 1366 / -0.051 | 399 / 0.079 | -0.130 |
| Üst periyot onayı | ≥10/10 | 1359 / -0.002 | 406 / -0.085 | 0.083 |

### Coin bazında (filtre açık)

| Coin | İşlem | Kazanma | Ort. net R | Test ort. R |
|---|---|---|---|---|
| BTC/USDT | 207 | 37.7% | -0.158 | -0.146 |
| ETH/USDT | 174 | 41.4% | 0.069 | 0.307 |
| SOL/USDT | 172 | 41.9% | 0.092 | 0.071 |
| XRP/USDT | 174 | 39.7% | -0.003 | 0.043 |
| DOGE/USDT | 168 | 43.5% | 0.083 | 0.163 |
| ADA/USDT | 160 | 41.9% | 0.083 | 0.234 |
| LINK/USDT | 183 | 36.1% | -0.080 | -0.044 |
| AVAX/USDT | 173 | 36.4% | -0.052 | 0.038 |
| LTC/USDT | 172 | 39.0% | -0.072 | 0.124 |
| BNB/USDT | 182 | 36.8% | -0.130 | -0.361 |
