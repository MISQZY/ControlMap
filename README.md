# ControlMap

Модульный плагин для **Paper / Spigot / Folia 1.20.5+**, объединяющий источники территорий и пользовательских POI-меток с популярными веб-картами через единое независимое ядро.

## Архитектура модулей

| Gradle-модуль | Роль |
|---|---|
| `:core` | Независимое ядро: геометрия (`PlotGeometry`, `Footprint`, разбиение отверстий), универсальная модель кадра (`RenderFrame`), шаблонизатор popup-карточек и SPI-контракты `TerritorySourceModule` / `MapPlatformModule` (+ `ControlMapAPI`). |
| `:source-towny` | Модуль источника **Towny**: порционный сбор городов/наций/участков, интеграции войн (`SiegeWar`, `FlagWar`, `EventWar`), PlaceholderAPI (`%controlmap_*%`) и иконки по уровням городов (`TownLevel`). |
| `:source-poi` | Встроенный модуль пользовательских POI-меток: настраиваемые типы, права (включая per-action), лимиты, кулдауны, описания (`/poi desc`), пагинация списка, опциональные цены через Vault, нативный **Dialog UI** (Minecraft 1.21.6+ Paper/Folia/Spigot) с fallback на чат-команды и команда `/poi`. |
| `:source-worldguard` | Модуль регионов **WorldGuard**: кубические и полигональные регионы, фильтрация по именам и флагам (включая унаследованные), кастомные флаги `controlmap-hidden`/`controlmap-color`/`controlmap-label`, иконки центров регионов (`center-icon`), 3D-высота `minY..maxY`, локализация флагов и автообновление при `/rg`. |
| `:source-warps` | Модуль публичных **варпов** (`EssentialsX`, `HuskHomes`, `CMI`): автоопределение провайдера, фильтрация по wildcard и автообновление при `/setwarp`/`/delwarp`. |
| `:source-shops` | Модуль **магазинов игроков** (`QuickShop-Hikari`, `ChestShop`): товар, цена, покупка/продажа, остаток, владелец и живой поиск по товарам на карте. |
| `:source-banners` | Встроенный ванильный модуль **баннеров и табличек** (без сторонних плагинов): переименованные баннеры, ПКМ картой по баннеру и таблички `[map]`/`[controlmap]` с автоочисткой при разрушении. |
| `:source-skyblock` | Модуль островов **SkyBlock** (`SuperiorSkyblock2`, `BentoBox` — BSkyBlock/AcidIsland/OneBlock): полигоны границ островов, иконка центра, владелец, участники, уровень и ценность. |
| `:map-bluemap` | Адаптер **BlueMap**: 2D/3D-маркеры, POI, веб-контролы JS/CSS, выпадашка отключения отдельных модулей, встроенный **поиск по маркерам с перелётом камеры** и динамическая смена языка в браузере. |
| `:map-squaremap` | Адаптер **squaremap**: слои `SimpleLayerProvider`, полигоны с отверстиями, якоря иконок через `IconRegistry` и popup-подсказки. |
| `:map-pl3xmap` | Адаптер **Pl3xMap v3**: слои `SimpleLayer`, полигоны с отверстиями, якоря `Icon` и автоперерегистрация после `/pl3xmap reload`. |
| `:map-dynmap` | Адаптер **Dynmap**: `MarkerAPI`, `MarkerSet`, `AreaMarker` (с поддержкой отверстий и высоты), точечные маркеры и пользовательские иконки. |
| `:plugin` | Хост-плагин `ControlMapPlugin`, автообнаружение модулей (`ServiceLoader` + `ControlMapAPI`), движок обновлений `ControlMapEngine`, команда `/controlmap` (`/cm`) и сборка единого fat JAR. |

## Установка

1. Убедитесь, что на сервере установлены **Paper / Spigot / Folia 1.20.5+** (Java 21+) и хотя бы один плагин веб-карты (**BlueMap**, **squaremap**, **Pl3xMap** или **Dynmap**) и/или источник данных (**Towny**, **WorldGuard**, **EssentialsX/HuskHomes/CMI**, **QuickShop-Hikari/ChestShop**, **SuperiorSkyblock2/BentoBox**; встроенные модули **POI** и **Map Banners** работают без внешних зависимостей).
2. Поместите `ControlMap-<version>.jar` в папку `plugins/`.
3. Запустите сервер — плагин создаст конфигурацию в `plugins/ControlMap/` и автоматически активирует модули, для которых найдены соответствующие плагины.

> **Локализация на картах**: **BlueMap** поддерживает живое переключение языка прямо в браузере (включая названия слоёв, групп, popup и POI). **squaremap**, **Pl3xMap** и **Dynmap** отображают язык, заданный в `locale` файла `plugins/ControlMap/config.yaml`.

## Конфигурация

После первого запуска в `plugins/ControlMap/` создаются:

- `config.yaml` — интервалы обновления (`refresh-ticks`, `full-rescan-ticks`), бюджет сбора на тик (`snapshot-entries-per-tick`, `snapshot-budget-millis`), `locale`, `ignored-worlds` и включение/отключение отдельных модулей (`modules.sources.*`, `modules.maps.*`).
- `integrations.yaml` — настройки отправки форматированных сообщений через **FlectonePulse**.
- `localization/messages_en.yaml`, `localization/messages_ru.yaml` — все сообщения команд, названия слоёв/групп и шаблоны popup.
- `modules/towny/config.yaml` и `modules/towny/layers.yaml` — фильтры Towny (`ignored-towns`, `min-town-blocks`, `min-residents`), замены в названиях, интеграции войн и стили слоёв + `town-levels` иконки.
- `modules/poi/config.yaml`, `modules/poi/poi-types.yaml`, `modules/poi/pois.yaml` — лимиты, кулдаун, типы POI-меток и хранилище созданных меток.
- `modules/worldguard/config.yaml` — игнорируемые регионы/миры, скрываемые технические флаги (`hidden-flags`) и слои WorldGuard (например, общие регионы и `pvp-zones` с `required-flags: { pvp: allow }`).
- `modules/warps/config.yaml` — фильтры варпов (`ignored-warps`) и стиль иконки/попапа (`EssentialsX`, `HuskHomes`, `CMI`).
- `modules/shops/config.yaml` — фильтры магазинов (`show-out-of-stock`, `hide-unlimited`) и стиль маркеров (`QuickShop-Hikari`, `ChestShop`).
- `modules/banners/config.yaml` и `banners.yaml` — настройки ванильных баннеров, тегов табличек (`[map]`, `[controlmap]`) и лимитов на игрока.
- `modules/skyblock/config.yaml` — стиль полигонов островов, иконки центра и лимит списка участников (`SuperiorSkyblock2`, `BentoBox`).

## Команды и права

### Управление плагином (`/cm`, `/controlmap`)
- `/cm reload` (`controlmap.reload`) — перезагрузить конфиги и модули (с автоматическим откатом при ошибке в конфиге).
- `/cm rescan` (`controlmap.rescan`) — запустить полную сверку всех источников.
- `/cm status` (`controlmap.status`) — показать метрики последнего снимка и последнюю ошибку (если была).
- `/cm modules` (`controlmap.modules`) — показать активные источники и подключённые карты.
- `/cm debug <имя>` (`controlmap.debug`) — инспекция объекта из любого активного источника (город Towny, ID POI, `мир:регион` WorldGuard, варп, магазин, баннер или остров SkyBlock).
- `controlmap.admin` — зонтичное право, включающее все 5 подкоманд `/cm` (по умолчанию `op`).

### Пользовательские POI (`/poi`, `/poicontrolmap`)
- `/poi` / `/poi menu [id]` / `/poi gui [id]` — открыть интерактивный **Dialog UI** (Paper/Folia/Spigot 1.21.6+) для создания, редактирования, локализации, переноса и удаления меток; на серверах/клиентах без Dialog API автоматически выполняется fallback на текстовые команды. Для прокси-связок (BungeeCord / старые версии Velocity), фильтрующих custom-click пакеты, в `modules/poi/config.yaml` доступен режим `dialogs.mode: command` (полностью поверх стандартных команд `/poi`).
- `/poi text` — показать текстовые команды управления.
- `/poi create <тип> [icon:<id>] [имя]`
- `/poi move <id> [x y z [мир]]` / `/poi movehere <id>`
- `/poi rename <id> <имя>` / `/poi desc <id> <текст|clear>` / `/poi locale <id> <локаль|default> <имя|clear>`
- `/poi icon <id> <иконка>` / `/poi delete <id>`
- `/poi list [тип] [owner:<ник>] [стр]` / `/poi info <id>` / `/poi types` / `/poi tp <id>`
- Основные права POI: `controlmap.poi.admin`, `controlmap.poi.type.<тип>` (или `controlmap.poi.type.*`), `controlmap.poi.manage.others`, `controlmap.poi.bypass.limit`, `controlmap.poi.bypass.cooldown`, `controlmap.poi.bypass.cost`, `controlmap.poi.tp`.
- Права Map Banners: `controlmap.banners.place` (по умолчанию `true`), `controlmap.banners.sign` (по умолчанию `true`), `controlmap.banners.bypass.limit` (`op`).

## Плейсхолдеры PlaceholderAPI (модуль Towny)

При включённом `placeholderapi.enabled: true` в `modules/towny/config.yaml` доступны:

| Плейсхолдер | Описание |
|---|---|
| `%controlmap_town%` | Название города игрока |
| `%controlmap_nation%` | Название нации |
| `%controlmap_mayor%` | Мэр города |
| `%controlmap_king%` | Король нации |
| `%controlmap_resident_count%` | Количество жителей |
| `%controlmap_claimed_plots%` | Количество занятых участков |
| `%controlmap_enemies_count%` | Количество врагов нации |
| `%controlmap_at_war%` | Идёт ли война (`true`/`false`) |
| `%controlmap_town_level%` | Номер уровня города (`TownLevel`) |
| `%controlmap_town_type%` | Название типа/размера города (`City`, `Town` и т.д.) |

## Обновление с TownyControlMap 0.2.0

Версия `1.0.0` представляет собой полный переезд на модульную платформу **ControlMap** со следующими несовместимыми изменениями:

1. **Имя плагина и JAR**: удалите старый `BlueMap-TownyControlMap-*.jar` из `plugins/`, чтобы не запускать два плагина параллельно.
2. **Каталог конфигурации**: плагин использует `plugins/ControlMap/`, а настройки Towny перенесены в `plugins/ControlMap/modules/towny/config.yaml` и `layers.yaml`.
3. **Команды и права**: `/tcm` заменён на `/cm` (`/controlmap`), права `townycontrolmap.*` → `controlmap.*`.
4. **PlaceholderAPI**: префикс `%townycontrolmap_*%` заменён на `%controlmap_*%`.

## Расширение через `ControlMapAPI`

Сторонние плагины могут подключать собственные источники территорий (`TerritorySourceModule`) или веб-карты (`MapPlatformModule`):

```java
ControlMapAPI.registry().ifPresent(registry ->
        registry.registerSource("my-source", MyTerritorySourceModule::new));
```

Модуль `:core` можно опубликовать локально для разработки аддонов:

```bash
./gradlew :core:publishToMavenLocal
```

## Локальная разработка

Требования: **JDK 21** (целевой байткод — **Java 21**).

```bash
# Запуск всех тестов по всем 13 модулям
./gradlew test

# Сборка плагина (единый fat JAR)
./gradlew shadowJar
```

Готовый JAR: `plugin/build/libs/ControlMap-<version>.jar`.

## Лицензия

Проект распространяется по лицензии [MIT](LICENSE). В состав плагина включена релокированная библиотека LocationTech JTS (см. `META-INF/LICENSE-jts.txt` внутри JAR).
