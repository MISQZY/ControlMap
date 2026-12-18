<div align="center">
  <h3>
    <a href="README.md">EN</a> |
    <a href="README-RU.md">RU</a>
  </h3>
</div>

<div align="center">
  <a href="https://github.com/MISQZY/ControlMap/releases">
    <img src=".github/assets/controlmap-icon.png" alt="ControlMap" width="180">
  </a>
</div>

<div align="center">
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Bukkit-1.20.5%2B-ED8B00?style=for-the-badge" alt="Bukkit"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Paper-1.20.5%2B-2196F3?style=for-the-badge" alt="Paper"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Purpur-1.20.5%2B-9C27B0?style=for-the-badge" alt="Purpur"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Folia-Supported-4CAF50?style=for-the-badge" alt="Folia"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Java-21%2B-007396?style=for-the-badge" alt="Java 21+"></a>

  <h1>ControlMap – Каждая территория и метка под вашим контролем!</h1>

  <a href="https://github.com/BlueMap-Minecraft/BlueMap"><img src="https://img.shields.io/badge/BlueMap-Supported-008CE0?style=for-the-badge" alt="BlueMap"></a>
  <a href="https://github.com/jpenilla/squaremap"><img src="https://img.shields.io/badge/squaremap-Supported-2ECC71?style=for-the-badge" alt="squaremap"></a>
  <a href="https://modrinth.com/plugin/pl3xmap"><img src="https://img.shields.io/badge/Pl3xMap_v3-Supported-9B59B6?style=for-the-badge" alt="Pl3xMap v3"></a>
  <a href="https://github.com/webbukkit/dynmap"><img src="https://img.shields.io/badge/Dynmap-Supported-E67E22?style=for-the-badge" alt="Dynmap"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/%D0%A0%D0%B5%D0%BB%D0%B8%D0%B7%D1%8B-%D0%A1%D0%BA%D0%B0%D1%87%D0%B0%D1%82%D1%8C-0058CC?style=for-the-badge" alt="Релизы"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-1E88E5?style=for-the-badge" alt="MIT License"></a>
</div>

## Что такое ControlMap? [![Спросить DeepWiki](https://deepwiki.com/badge.svg)](https://deepwiki.com/MISQZY/ControlMap)

ControlMap – это модульный **плагин для серверов Minecraft** на **Bukkit, Paper, Purpur и Folia**, который объединяет все территории, приваты, варпы, магазины, острова, ванильные баннеры и пользовательские POI-метки в единый независимый движок и публикует их на **любые подключённые веб-карты одновременно**.

Чистые настройки по умолчанию для быстрого старта, глубокая кастомизация слоёв, иконок, шаблонов popup и локализаций – для крупных серверов.

### Почему ControlMap вместо обычных аддонов?

| Возможность | ControlMap | Типичный аддон для карт |
|---|:---:|:---:|
| Единое ядро для BlueMap, squaremap, Pl3xMap v3 и Dynmap одновременно | ✅ | ❌ (отдельный плагин на карту) |
| Порционный сбор снимков с бюджетом на тик – без просадок TPS | ✅ | ❌ |
| Асинхронная обработка геометрии (JTS, разбиение отверстий) и рендер | ✅ | ⚠️ (часто на main thread) |
| Полная поддержка **Folia** (`RegionScheduler` / `GlobalRegionScheduler`) | ✅ | ❌ |
| Нативный **Dialog UI** (Minecraft 1.21.6+) для `/poi` с fallback на чат | ✅ | ❌ |
| Живое переключение языка, поиск с перелётом и фильтры слоёв в BlueMap | ✅ | ❌ |
| Автобэкапы, восстановление YAML и опциональные **SQLite / MySQL / MariaDB** | ✅ | ❌ |
| Откат при ошибке `/cm reload` – сервер никогда не теряет рабочие слои | ✅ | ❌ |
| Модульная архитектура SPI + публичный `ControlMapAPI` | ✅ | ⚠️ (редко) |
| Открытый исходный код (MIT) и полностью бесплатно | ✅ | ⚠️ (часто платные версии) |

### Требования

**Требуется** Java 21 или выше на любой платформе.

| Платформа | Поддерживаемые версии |
|---|---|
| **Bukkit / Paper / Purpur** | 1.20.5 – Последняя |
| **Folia** | 1.20.5 – Последняя |

### Файлы конфигурации (`plugins/ControlMap/`)

| Файл | Назначение |
|---|---|
| `config.yaml` | Интервалы обновления, бюджет тика, локаль, БД, бэкапы, update-checker, включение модулей |
| `integrations.yaml` | Интеграция форматирования сообщений через **FlectonePulse** |
| `localization/messages_*.yaml` | Тексты команд, названия слоёв/групп и HTML-шаблоны popup (`en`, `ru`) |
| `modules/towny/config.yaml` и `layers.yaml` | Фильтры Towny, войны, стили слоёв и иконки `TownLevel` |
| `modules/poi/config.yaml`, `poi-types.yaml`, `pois.yaml` / `pois.db` | Типы POI, права, лимиты, цены Vault, Dialog UI, YAML/SQLite база меток |
| `modules/worldguard/config.yaml` | Фильтры регионов, скрытые флаги, кастомные флаги `controlmap-*` и слои WorldGuard |
| `modules/warps/config.yaml` | Фильтры варпов (`ignored-warps`) и стиль маркеров |
| `modules/shops/config.yaml` | Фильтры наличия (`show-out-of-stock`, `hide-unlimited`) и стиль магазинов |
| `modules/banners/config.yaml` и `banners.yaml` / `banners.db` | Настройки ванильных баннеров, табличек `[map]`, лимитов и YAML/SQLite хранилища |
| `modules/skyblock/config.yaml` | Границы островов, иконка центра и лимит списка участников |
| `modules/griefprevention/config.yaml` | Приваты игроков, админ-приваты, подприваты и минимальная площадь |
| `modules/lands/config.yaml` | Земли Lands, слияние чанков в полигоны, цвета земель/наций и баланс |
| `modules/husktowns/config.yaml` | Города HuskTowns, биография, уровень, казна и слияние чанков |
| `modules/factions/config.yaml` | Фракции FactionsUUID / SaberFactions, сила, лидер и границы клаймов |
| `modules/plotsquared/config.yaml` | Участки PlotSquared (включая объединённые), владельцы и доверенные игроки |

## 🗺️ Один снимок – четыре веб-карты

Движок `ControlMapEngine` собирает данные один раз в универсальный `RenderFrame` и публикует сразу на все активные карты:

<div align="center">
  <img src=".github/assets/controlmap-icon-animated.gif" alt="Орбита поддерживаемых карт ControlMap" width="180">
</div>

| Платформа | Возможности |
|---|---|
| 🌐 **BlueMap** | 2D-полигоны с отверстиями, 3D-экструзия, POI-маркеры, веб-панель слоёв, поиск с перелётом камеры и живая смена языка в браузере |
| 🟩 **squaremap** | Слои `SimpleLayerProvider`, полигоны с отверстиями, асинхронные иконки через `IconRegistry`, экранированные tooltip/popup |
| 🟪 **Pl3xMap v3** | Слои `SimpleLayer`, полигоны с отверстиями, иконки `IconImage` и автоперерегистрация после `/pl3xmap reload` |
| 🟧 **Dynmap** | `MarkerSet`, `AreaMarker` с асинхронным JTS-разбиением отверстий, 3D-диапазон `Y` и пользовательские иконки |

> **Локализация на картах**: **BlueMap** переключает язык слоёв, групп, popup и POI прямо в браузере на лету. **squaremap**, **Pl3xMap** и **Dynmap** используют `locale` из `config.yaml`.

## 📍 Встроенные POI и нативный Dialog UI (1.21.6+)

Модуль `:source-poi` работает без сторонних зависимостей:

- Настраиваемые типы меток, множественные иконки, per-action права, лимиты, кулдауны и описания (`/poi desc`).
- Опциональная оплата создания и переноса через **Vault** (`cost-create`, `cost-move`) с откатом при ошибке.
- Проверка защищённых территорий (**WorldGuard**, **Towny**, **GriefPrevention** – `respect-protections: true`) и публичные Bukkit-события: `PoiPreCreateEvent`, `PoiCreateEvent`, `PoiPreMoveEvent`, `PoiMoveEvent`, `PoiDeleteEvent`.
- Хранение в **YAML** (по умолчанию), **SQLite**, **MySQL** или **MariaDB** (общая секция `database:` в `config.yaml` с автоимпортом из `pois.yaml`), плюс переносимый JSON-экспорт/импорт через `/cm export` и `/cm import`.
- Интерактивное меню **Minecraft Dialog API** (Paper/Folia 1.21.6+) с MiniMessage-оформлением, многострочными полями, режимом `dialogs.mode: command` для прокси и автоматическим fallback на чат-команды для старых клиентов.

## 🚩 Ванильные баннеры и таблички `[map]`

Модуль `:source-banners` не требует сторонних плагинов:

- Переименованные на наковальне баннеры и ПКМ картой по баннеру создают/удаляют маркеры.
- Таблички с `[map]` или `[controlmap]` в первой строке автоматически появляются на карте.
- Автоочистка маркеров при разрушении, взрыве, сгорании, сдвиге поршнем, опадании листвы и падении опорного блока (полностью безопасно для Folia).

## 🔍 Умная панель управления и поиск в BlueMap

- Выпадающее меню слоёв прямо в панели BlueMap: включение и отключение целых модулей одним кликом с сохранением состояния в `localStorage`.
- Живой поиск по городам, регионам, приватам, POI, варпам, магазинам и островам с фильтрами по модулям, отображением координат, кнопкой копирования `/tp` и плавным перелётом камеры с авто-включением скрытого слоя.
- Группировка слоёв с локализованными заголовками в боковом меню.

## 🎮 Команды и права

### Управление плагином (`/cm`, `/controlmap`)

| Команда | Право | Описание |
|---|---|---|
| `/cm reload` | `controlmap.reload` | Перезагрузить конфиги и модули с автоматическим откатом при ошибке |
| `/cm rescan` | `controlmap.rescan` | Запустить полную сверку всех источников |
| `/cm status` | `controlmap.status` | Показать метрики последнего снимка и статус обновлений ControlMap |
| `/cm modules` | `controlmap.modules` | Показать активные модули источников и веб-карт |
| `/cm debug <имя>` | `controlmap.debug` | Инспекция сущности из любого активного источника |
| `/cm backup [create\|list]` | `controlmap.backup` | Создать резервную копию конфигов/данных или посмотреть список бэкапов |
| `/cm export [poi]` | `controlmap.backup` | Экспортировать метки источника в JSON (`plugins/ControlMap/exports/`) |
| `/cm import <файл> [--replace]` | `controlmap.backup` | Импортировать POI из JSON (добавить новые или заменить существующие с `--replace`) |

Зонтичное право: `controlmap.admin` (включает все подкоманды управления, по умолчанию `op`).

### Пользовательские POI (`/poi`, `/poicontrolmap`)

Доступные подкоманды: `/poi` `/poi menu [id]` `/poi text` `/poi create <тип> [icon:<id>] [имя]` `/poi move <id> [x y z [мир]]` `/poi movehere <id>` `/poi rename <id> [имя]` `/poi desc <id> [текст|clear]` `/poi locale <id> <локаль> [имя|clear]` `/poi icon <id> <иконка>` `/poi delete <id>` `/poi list [тип] [owner:<ник>] [стр]` `/poi info <id>` `/poi types` `/poi tp <id>`

Основные права: `controlmap.poi.admin`, `controlmap.poi.type.<тип>` (`controlmap.poi.type.*`), `controlmap.poi.manage.others`, `controlmap.poi.bypass.limit`, `controlmap.poi.bypass.cooldown`, `controlmap.poi.bypass.cost`, `controlmap.poi.bypass.protection`, `controlmap.poi.tp`.

Права Map Banners: `controlmap.banners.place` (`true`), `controlmap.banners.sign` (`true`), `controlmap.banners.bypass.limit` (`op`).

## 🧩 Плейсхолдеры PlaceholderAPI (Towny)

При `placeholderapi.enabled: true` в `modules/towny/config.yaml`:

`%controlmap_town%` · `%controlmap_nation%` · `%controlmap_mayor%` · `%controlmap_king%` · `%controlmap_resident_count%` · `%controlmap_claimed_plots%` · `%controlmap_enemies_count%` · `%controlmap_at_war%` · `%controlmap_town_level%` · `%controlmap_town_type%`

## 🤝 Интеграция с плагинами

| Плагин | Что даёт |
|---|---|
| 🏰 **[Towny](https://github.com/TownyAdvanced/Towny)** (+ **SiegeWar**, **FlagWar**, **EventWar**) | Города, нации, участки, статусы войн и иконки по `TownLevel` |
| 🛡️ **[WorldGuard](https://enginehub.org/worldguard)** | Кубические и полигональные регионы, кастомные флаги `controlmap-*`, слои по флагам |
| 🧱 **[GriefPrevention](https://github.com/TechFortress/GriefPrevention)** | Приваты игроков и админ-приваты с автообновлением по событиям и фильтром площади |
| 🗺️ **[Lands](https://www.spigotmc.org/resources/lands.53313/)** | Объединённые полигоны земель, привязка к нациям, участники, баланс и цвета |
| 🏘️ **[HuskTowns](https://github.com/WiIIiam278/HuskTowns)** | Города HuskTowns, чанк-полигоны, мэр, уровень, биография и казна |
| ⚔️ **[FactionsUUID](https://www.spigotmc.org/resources/factionsuuid.1035/)** / **SaberFactions** | Территории фракций, лидер, участники, сила (power) и цвета |
| 📐 **[PlotSquared](https://intellectualsites.github.io/plotsquared-documentation/)** | Участки и объединённые мегаплоты, владельцы, доверенные игроки и алиасы |
| 🧭 **[EssentialsX](https://essentialsx.net/)** / **HuskHomes** / **CMI** | Публичные серверные варпы с автообновлением и фильтрацией кросс-серверных/скрытых варпов |
| 🛒 **[QuickShop-Hikari](https://github.com/QuickShop-Community/QuickShop-Hikari)** / **QuickShop** / **ChestShop** | Магазины игроков: товар, цена, покупка/продажа, остаток и владелец |
| 🏝️ **[SuperiorSkyblock2](https://bg-software.com/superiorskyblock/)** / **BentoBox** | Полигоны границ островов, иконка центра, участники, уровень и ценность |
| 💰 **[Vault](https://github.com/MilkBowl/VaultAPI)** | Опциональная оплата создания и переноса POI-меток |
| 💬 **[FlectonePulse](https://github.com/Flectone/FlectonePulse)** | Форматирование чат-сообщений с тегами `<fcolor:*>` и пер-игроковой локализацией |
| 🧩 **[PlaceholderAPI](https://github.com/PlaceholderAPI/PlaceholderAPI)** | Плейсхолдеры `%controlmap_*%` для чата, TAB и скорбордов |

## ⚙️ Расширение через `ControlMapAPI`

Сторонние плагины могут регистрировать собственные источники (`TerritorySourceModule`) или платформы карт (`MapPlatformModule`):

```java
ControlMapAPI.registry().ifPresent(registry ->
        registry.registerSource("my-source", MyTerritorySourceModule::new));
```

Локальная публикация `:core` для разработки аддонов:

```bash
./gradlew :core:publishToMavenLocal
```

## 🔄 Обновление с TownyControlMap 0.2.0

Версия `1.0.0+` – полный переход на модульную архитектуру **ControlMap**:
1. Удалите старый `BlueMap-TownyControlMap-*.jar` из `plugins/` и поместите новый `ControlMap-<version>.jar`.
2. При первом запуске `LegacyConfigMigrator` **автоматически перенесёт** основные настройки, фильтры Towny, `layers.yml`, `points.yml` и `pois.yml` из `plugins/BlueMap-TownyControlMap/` в `plugins/ControlMap/` (старая папка останется нетронутой).
3. Команды и права: `/tcm` → `/cm` (`/controlmap`), `townycontrolmap.*` → `controlmap.*`.
4. Плейсхолдеры: `%townycontrolmap_*%` → `%controlmap_*%`.

## 🛠️ Локальная сборка

Требуется **JDK 21** (целевой байткод – Java 21):

```bash
# Запуск всех тестов по всем модулям
./gradlew test

# Сборка единого fat JAR (plugin/build/libs/ControlMap-<version>.jar)
./gradlew shadowJar
```

## 🙏 Благодарности

ControlMap основан на этих проектах:

- 📐 **[LocationTech JTS](https://github.com/locationtech/jts)** – разбиение полигонов с отверстиями (релокирована в JAR, см. `META-INF/LICENSE-jts.txt`)
- 🗺️ **[BlueMap](https://github.com/BlueMap-Minecraft/BlueMap)**, **[squaremap](https://github.com/jpenilla/squaremap)**, **[Pl3xMap](https://modrinth.com/plugin/pl3xmap)**, **[Dynmap](https://github.com/webbukkit/dynmap)** – API веб-карт
- 💬 **[FlectonePulse](https://github.com/Flectone/FlectonePulse)** – интеграция форматирования, вдохновение для иконки и документации
- 🎨 **[Adventure](https://github.com/KyoriPowered/adventure)** – форматирование текстовых компонентов и MiniMessage
- ☕ **[PaperMC](https://papermc.io/)** – современный Bukkit / Paper / Folia API

И спасибо сообществу! Каждая звезда на GitHub, баг-репорт и PR делают ControlMap лучше ⭐

Распространяется по лицензии [MIT](LICENSE).
