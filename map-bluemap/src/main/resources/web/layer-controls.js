(() => {
    if (window.__controlMapControlsLoaded) {
        return;
    }
    window.__controlMapControlsLoaded = true;
    const svgNs = "http://www.w3.org/2000/svg";
    const scriptUrl = document.currentScript?.src;
    const settingsUrl = scriptUrl
        ? new URL("controls-settings.txt", scriptUrl)
        : new URL("control-map/controls-settings.txt", location.href);
    let labels = new URLSearchParams();
    let settingsBody;
    const layerLabels = new Map();
    const renderOrders = new Map();
    const pointSizes = new Map();
    const pointPathSizes = new Map();
    const groupHeadings = new Map();
    const popupSelector = ".control-map-popup";
    const domParser = new DOMParser();
    const activeTemplates = new WeakMap();
    const hiddenModulesKey = "control-map.hidden-modules";
    let appliedShapes = new WeakMap();
    let appliedShapeLocales = new WeakMap();
    let appliedPointLocales = new WeakMap();
    let appliedPointSizes = new WeakMap();
    const shapeLabelCache = new Map();
    const enforcedHiddenSetObjects = new WeakSet();
    let hiddenModules = loadHiddenModules();
    let layersButton = null;
    let layersPanel = null;
    let layersOpen = false;
    let lastLayersSignature = "";
    const hookedMarkerSetMaps = new WeakSet();
    let searchButton = null;
    let searchPanel = null;
    let searchInput = null;
    let searchFilters = null;
    let searchResults = null;
    let searchOpen = false;
    let searchModuleFilter = "";
    let searchEntriesCache = null;
    let searchEntriesLocale = "";
    let searchEntriesSetsRef = null;
    let searchEntriesMapId = "";
    let observedMapContainer = null;
    let mapContainerObserver = null;
    const pendingPopupNodes = new Set();
    let popupFlushScheduled = false;

    function flushPendingPopups() {
        popupFlushScheduled = false;
        if (!pendingPopupNodes.size) {
            return;
        }
        const locale = currentLocale();
        const nodes = [...pendingPopupNodes];
        pendingPopupNodes.clear();
        for (const node of nodes) {
            if (!node.isConnected) {
                continue;
            }
            if (node.matches(popupSelector)) {
                updatePopup(node, locale);
            } else if (node.childElementCount > 0) {
                node.querySelectorAll(popupSelector).forEach(popup => updatePopup(popup, locale));
            }
        }
    }

    function loadHiddenModules() {
        try {
            const raw = localStorage.getItem(hiddenModulesKey);
            if (!raw) {
                return new Map();
            }
            const parsed = JSON.parse(raw);
            const result = new Map();
            if (Array.isArray(parsed)) {
                for (const [moduleId, saved] of parsed) {
                    if (typeof moduleId === "string" && Array.isArray(saved)) {
                        result.set(moduleId, new Map(saved));
                    }
                }
            }
            return result;
        } catch {
            return new Map();
        }
    }

    function saveHiddenModules() {
        try {
            if (!hiddenModules.size) {
                localStorage.removeItem(hiddenModulesKey);
                return;
            }
            const serialized = [...hiddenModules.entries()]
                .map(([moduleId, saved]) => [moduleId, [...saved.entries()]]);
            localStorage.setItem(hiddenModulesKey, JSON.stringify(serialized));
        } catch {
            // Ignore storage errors in restricted browser contexts.
        }
    }

    function createSvg(paths) {
        const svg = document.createElementNS(svgNs, "svg");
        svg.setAttribute("viewBox", "0 0 24 24");
        svg.setAttribute("fill", "none");
        svg.setAttribute("stroke", "currentColor");
        svg.setAttribute("stroke-width", "2");
        svg.setAttribute("stroke-linecap", "round");
        svg.setAttribute("stroke-linejoin", "round");
        svg.setAttribute("aria-hidden", "true");
        svg.classList.add("control-map-icon");
        for (const spec of paths) {
            const el = document.createElementNS(svgNs, spec.tag);
            for (const [k, v] of Object.entries(spec.attrs)) {
                el.setAttribute(k, v);
            }
            svg.append(el);
        }
        return svg;
    }

    function createLayersIcon() {
        return createSvg([
            {tag: "polygon", attrs: {points: "12 3 2 8 12 13 22 8 12 3"}},
            {tag: "polyline", attrs: {points: "2 13 12 18 22 13"}},
            {tag: "polyline", attrs: {points: "2 18 12 23 22 18"}}
        ]);
    }

    function createSearchIcon() {
        return createSvg([
            {tag: "circle", attrs: {cx: "11", cy: "11", r: "7"}},
            {tag: "line", attrs: {x1: "16.5", y1: "16.5", x2: "21", y2: "21"}}
        ]);
    }

    function positionDropdown(panel, anchor) {
        if (!panel || !anchor) {
            return;
        }
        const rect = anchor.getBoundingClientRect();
        const panelWidth = panel.offsetWidth || 240;
        const margin = 8;
        let left = rect.left + rect.width / 2 - panelWidth / 2;
        left = Math.max(margin, Math.min(left, window.innerWidth - panelWidth - margin));
        panel.style.left = Math.round(left) + "px";
        panel.style.top = Math.round(rect.bottom + 6) + "px";
    }

    function themedAppRoot(toolbar) {
        return toolbar?.parentElement || document.querySelector("#app > #app") || document.getElementById("app");
    }

    function createLayersControls() {
        const trigger = document.createElement("button");
        trigger.id = "control-map-toggle-button";
        trigger.type = "button";
        trigger.className = "control-map-toggle-button";
        trigger.setAttribute("aria-haspopup", "true");
        trigger.setAttribute("aria-controls", "control-map-layers-panel");
        trigger.setAttribute("aria-expanded", "false");
        trigger.append(createLayersIcon());
        trigger.addEventListener("click", event => {
            event.stopPropagation();
            toggleLayersDropdown(!layersOpen);
        });

        const panel = document.createElement("div");
        panel.id = "control-map-layers-panel";
        panel.className = "control-map-layers-panel";
        panel.hidden = true;
        panel.addEventListener("click", event => event.stopPropagation());

        layersButton = trigger;
        layersPanel = panel;
    }

    function toggleLayersDropdown(open) {
        layersOpen = Boolean(open);
        if (layersOpen && searchOpen) {
            toggleSearch(false);
        }
        if (!layersPanel || !layersButton) {
            return;
        }
        layersPanel.hidden = !layersOpen;
        layersButton.setAttribute("aria-expanded", String(layersOpen));
        if (layersOpen) {
            lastLayersSignature = "";
            renderLayersDropdown(currentLocale(), markerSets());
            positionDropdown(layersPanel, layersButton);
        }
    }

    function moduleOfSet(setId) {
        return labels.get("module-of." + setId) || labels.get("group-of." + setId) || "controlmap";
    }

    function moduleLabel(moduleId, locale) {
        return translated("module." + moduleId + ".", locale)
            || labels.get("module." + moduleId + ".en")
            || translated("group." + moduleId + ".", locale)
            || labels.get("group." + moduleId + ".en")
            || moduleId;
    }

    function activeModules(sets) {
        const modules = new Map();
        for (const [setId, set] of managedSets(sets)) {
            const moduleId = moduleOfSet(setId);
            if (!modules.has(moduleId)) {
                modules.set(moduleId, []);
            }
            modules.get(moduleId).push([setId, set]);
        }
        return modules;
    }

    function persistNativeVisibility(setId, set, visible) {
        if (set?.data && typeof set.data.saveState === "function") {
            try {
                set.data.saveState();
                return;
            } catch {
                // Fall back to direct BlueMap localStorage key below.
            }
        }
        if (typeof setId !== "string" || !setId) {
            return;
        }
        try {
            localStorage.setItem(
                "bluemap-markerset-" + encodeURIComponent(setId) + "-visible",
                JSON.stringify(Boolean(visible))
            );
        } catch {
            // Ignore storage errors in restricted browser contexts.
        }
    }

    function syncHiddenModulesToNativeStorage() {
        for (const saved of hiddenModules.values()) {
            for (const setId of saved.keys()) {
                persistNativeVisibility(setId, null, false);
            }
        }
    }

    function applyModuleVisibility(moduleId, visible, sets) {
        const moduleSets = activeModules(sets).get(moduleId) || [];
        if (visible) {
            const saved = hiddenModules.get(moduleId);
            if (saved) {
                const anySavedVisible = moduleSets.some(([setId]) => saved.get(setId) === true);
                const applied = new Set();
                for (const [setId, set] of moduleSets) {
                    const targetVisible = anySavedVisible
                        ? (saved.has(setId) ? Boolean(saved.get(setId)) : true)
                        : true;
                    set.visible = targetVisible;
                    persistNativeVisibility(setId, set, targetVisible);
                    applied.add(setId);
                }
                for (const [setId, prevVisible] of saved) {
                    if (!applied.has(setId)) {
                        persistNativeVisibility(setId, null, prevVisible);
                    }
                }
                hiddenModules.delete(moduleId);
            } else {
                for (const [setId, set] of moduleSets) {
                    set.visible = true;
                    persistNativeVisibility(setId, set, true);
                }
            }
        } else {
            const saved = hiddenModules.get(moduleId) || new Map();
            for (const [setId, set] of moduleSets) {
                if (!saved.has(setId)) {
                    saved.set(setId, Boolean(set.visible));
                }
                set.visible = false;
                enforcedHiddenSetObjects.add(set);
                persistNativeVisibility(setId, set, false);
            }
            hiddenModules.set(moduleId, saved);
        }
    }

    function setModuleVisible(moduleId, visible, sets) {
        applyModuleVisibility(moduleId, visible, sets);
        saveHiddenModules();
        updateControls();
        if (layersOpen) {
            renderLayersDropdown(currentLocale(), markerSets());
        }
    }

    function setAllModulesVisible(visible, sets) {
        const modules = activeModules(sets);
        for (const moduleId of modules.keys()) {
            applyModuleVisibility(moduleId, visible, sets);
        }
        saveHiddenModules();
        updateControls();
        if (layersOpen) {
            renderLayersDropdown(currentLocale(), markerSets());
        }
    }

    function isModuleHidden(moduleId, moduleSets) {
        return !moduleSets.some(([, set]) => set.visible);
    }

    function renderLayersDropdown(locale, sets) {
        if (!layersPanel) {
            return;
        }
        const modules = activeModules(sets);
        const signatureParts = [locale];
        for (const [moduleId, moduleSets] of modules) {
            const hidden = isModuleHidden(moduleId, moduleSets);
            signatureParts.push(moduleId + ":" + (hidden ? "0" : "1"));
        }
        const signature = signatureParts.join("|");
        if (signature === lastLayersSignature) {
            return;
        }
        lastLayersSignature = signature;
        layersPanel.replaceChildren();

        const header = document.createElement("div");
        header.className = "control-map-layers-header";
        header.textContent = translated("toolbar.layers.", locale)
            || labels.get("toolbar.layers.en") || "ControlMap layers";
        layersPanel.append(header);

        const list = document.createElement("div");
        list.className = "control-map-layers-list";
        let anyVisible = false;
        for (const [moduleId, moduleSets] of modules) {
            const hidden = isModuleHidden(moduleId, moduleSets);
            if (!hidden) {
                anyVisible = true;
            }
            const row = document.createElement("button");
            row.type = "button";
            row.className = "control-map-module-row";
            row.setAttribute("role", "switch");
            row.setAttribute("aria-checked", String(!hidden));

            const nameSpan = document.createElement("span");
            nameSpan.className = "control-map-module-name";
            nameSpan.textContent = moduleLabel(moduleId, locale);

            const switchEl = document.createElement("span");
            switchEl.className = "control-map-module-switch";
            switchEl.setAttribute("aria-hidden", "true");

            row.append(nameSpan, switchEl);
            row.addEventListener("click", () => {
                const currentSets = markerSets();
                const currentModuleSets = activeModules(currentSets).get(moduleId) || [];
                setModuleVisible(moduleId, isModuleHidden(moduleId, currentModuleSets), currentSets);
            });
            list.append(row);
        }
        layersPanel.append(list);

        if (modules.size > 0) {
            const footer = document.createElement("button");
            footer.type = "button";
            footer.className = "control-map-layers-footer";
            const actionKey = anyVisible ? "hide" : "show";
            footer.textContent = translated("toolbar." + actionKey + ".", locale)
                || labels.get("toolbar." + actionKey + ".en")
                || (anyVisible ? "Hide all layers" : "Show all layers");
            footer.addEventListener("click", () => {
                const currentSets = markerSets();
                const currentModules = activeModules(currentSets);
                const currentlyAnyVisible = [...currentModules.entries()]
                    .some(([id, mSets]) => !isModuleHidden(id, mSets));
                setAllModulesVisible(!currentlyAnyVisible, currentSets);
            });
            layersPanel.append(footer);
        }
    }

    function createSearchControls() {
        const trigger = document.createElement("button");
        trigger.id = "control-map-search-button";
        trigger.type = "button";
        trigger.className = "control-map-search-button";
        trigger.setAttribute("aria-haspopup", "true");
        trigger.setAttribute("aria-controls", "control-map-search-panel");
        trigger.setAttribute("aria-expanded", "false");
        trigger.append(createSearchIcon());
        trigger.addEventListener("click", event => {
            event.stopPropagation();
            toggleSearch(!searchOpen);
        });

        const panel = document.createElement("div");
        panel.id = "control-map-search-panel";
        panel.className = "control-map-search-panel";
        panel.hidden = true;
        panel.addEventListener("click", event => event.stopPropagation());

        const input = document.createElement("input");
        input.type = "search";
        input.className = "control-map-search-input";
        input.autocomplete = "off";
        input.addEventListener("input", renderSearchResults);
        input.addEventListener("keydown", event => {
            if (event.key === "Escape") {
                toggleSearch(false);
                searchButton?.focus();
            } else if (event.key === "Enter") {
                const first = searchResults?.querySelector(".control-map-search-item");
                if (first) {
                    first.click();
                }
            }
        });

        const filters = document.createElement("div");
        filters.className = "control-map-search-filters";
        filters.hidden = true;

        const list = document.createElement("div");
        list.className = "control-map-search-results";

        panel.append(input, filters, list);
        searchButton = trigger;
        searchPanel = panel;
        searchInput = input;
        searchFilters = filters;
        searchResults = list;
    }

    function toggleSearch(open) {
        searchOpen = Boolean(open);
        if (searchOpen && layersOpen) {
            toggleLayersDropdown(false);
        }
        if (!searchPanel || !searchButton) {
            return;
        }
        searchPanel.hidden = !searchOpen;
        searchButton.setAttribute("aria-expanded", String(searchOpen));
        if (searchOpen) {
            searchEntriesCache = null;
            renderSearchResults();
            positionDropdown(searchPanel, searchButton);
            searchInput?.focus();
            searchInput?.select();
        } else {
            searchEntriesCache = null;
        }
    }

    function collectSearchEntries(locale) {
        const sets = markerSets();
        const entries = [];
        const seen = new Set();
        for (const [setId, set] of managedSets(sets)) {
            const layerName = localizedLabel(setId, locale) || set.data?.label || setId;
            const moduleId = moduleOfSet(setId);
            for (const marker of set.markers?.values() || []) {
                const rawLabel = marker.data?.label;
                if (typeof rawLabel !== "string" || !rawLabel.trim()) {
                    continue;
                }
                const label = rawLabel.trim();
                const pos = marker.position || marker.data?.position;
                if (!pos || !Number.isFinite(pos.x) || !Number.isFinite(pos.z)) {
                    continue;
                }
                const markerId = typeof marker.data?.id === "string" ? marker.data.id : "";
                const entityId = (marker.data?.type === "shape" || marker.data?.type === "extrude")
                    ? markerId.replace(/\.\d+$/, "")
                    : markerId;
                const dedupeKey = entityId
                    ? setId + "\0id:" + entityId
                    : setId + "\0" + label.toLowerCase() + "@" + Math.round(pos.x) + "," + Math.round(pos.z);
                if (seen.has(dedupeKey)) {
                    continue;
                }
                seen.add(dedupeKey);
                entries.push({
                    label,
                    lower: label.toLowerCase(),
                    layerName,
                    moduleId,
                    setId,
                    set,
                    x: pos.x,
                    y: Number.isFinite(pos.y) ? pos.y : 64,
                    z: pos.z
                });
            }
        }
        return entries;
    }

    function focusMarkerEntry(entry) {
        if (entry.moduleId && hiddenModules.has(entry.moduleId)) {
            setModuleVisible(entry.moduleId, true, markerSets());
        }
        if (entry.set && !entry.set.visible) {
            entry.set.visible = true;
            persistNativeVisibility(entry.setId || entry.set.data?.id || "", entry.set, true);
        }
        const viewer = window.bluemap?.mapViewer;
        const controls = viewer?.controlsManager;
        if (typeof controls?.controls?.stopFollowingPlayerMarker === "function") {
            controls.controls.stopFollowingPlayerMarker();
        }
        const targetY = controls && controls.distance === 0 ? entry.y + 12 : entry.y;
        if (controls?.position?.set) {
            controls.position.set(entry.x, targetY, entry.z);
        } else if (controls?.position) {
            controls.position.x = entry.x;
            controls.position.y = targetY;
            controls.position.z = entry.z;
        }
        if (controls && typeof controls.distance === "number" && controls.distance > 250) {
            controls.distance = 200;
        }
        toggleSearch(false);
        updateControls();
    }

    function copyTextToClipboard(text) {
        if (navigator.clipboard && typeof navigator.clipboard.writeText === "function") {
            return navigator.clipboard.writeText(text).catch(() => fallbackCopyText(text));
        }
        return Promise.resolve(fallbackCopyText(text));
    }

    function fallbackCopyText(text) {
        try {
            const area = document.createElement("textarea");
            area.value = text;
            area.setAttribute("readonly", "");
            area.style.position = "fixed";
            area.style.opacity = "0";
            document.body.append(area);
            area.select();
            document.execCommand("copy");
            area.remove();
        } catch {
            // Ignore clipboard errors in restricted contexts.
        }
    }

    function renderSearchFilters(locale, entries) {
        if (!searchFilters) {
            return;
        }
        const moduleIds = [];
        const seen = new Set();
        for (const entry of entries) {
            if (entry.moduleId && !seen.has(entry.moduleId)) {
                seen.add(entry.moduleId);
                moduleIds.push(entry.moduleId);
            }
        }
        if (searchModuleFilter && !seen.has(searchModuleFilter)) {
            searchModuleFilter = "";
        }
        if (moduleIds.length <= 1) {
            searchFilters.hidden = true;
            searchFilters.replaceChildren();
            return;
        }
        searchFilters.hidden = false;
        searchFilters.replaceChildren();
        const addChip = (id, text) => {
            const chip = document.createElement("button");
            chip.type = "button";
            chip.className = "control-map-search-chip";
            chip.setAttribute("aria-pressed", String(searchModuleFilter === id));
            chip.textContent = text;
            chip.addEventListener("click", () => {
                searchModuleFilter = id;
                renderSearchResults();
            });
            searchFilters.append(chip);
        };
        const allLabel = translated("toolbar.search-all.", locale) || labels.get("toolbar.search-all.en") || "All";
        addChip("", allLabel);
        for (const id of moduleIds) {
            addChip(id, moduleLabel(id, locale));
        }
    }

    function renderSearchResults() {
        if (!searchResults || !searchInput) {
            return;
        }
        const locale = currentLocale();
        const query = searchInput.value.trim().toLowerCase();
        const currentSets = markerSets();
        const currentMapId = window.bluemap?.mapViewer?.map?.data?.id || "";
        if (!searchEntriesCache || searchEntriesLocale !== locale
                || searchEntriesSetsRef !== currentSets || searchEntriesMapId !== currentMapId) {
            searchEntriesCache = collectSearchEntries(locale);
            searchEntriesLocale = locale;
            searchEntriesSetsRef = currentSets;
            searchEntriesMapId = currentMapId;
        }
        renderSearchFilters(locale, searchEntriesCache);
        const byModule = searchModuleFilter
            ? searchEntriesCache.filter(e => e.moduleId === searchModuleFilter)
            : searchEntriesCache;
        const filtered = query
            ? byModule.filter(e => e.lower.includes(query)
                || e.layerName.toLowerCase().includes(query)
                || moduleLabel(e.moduleId, locale).toLowerCase().includes(query))
            : byModule;
        const matches = filtered.slice().sort((a, b) => a.label.localeCompare(b.label)).slice(0, 16);
        searchResults.replaceChildren();
        if (!matches.length) {
            const empty = document.createElement("div");
            empty.className = "control-map-search-empty";
            empty.textContent = translated("toolbar.search-empty.", locale)
                || labels.get("toolbar.search-empty.en") || "No matching markers";
            searchResults.append(empty);
            return;
        }
        const copyTitle = translated("toolbar.copy-tp.", locale) || labels.get("toolbar.copy-tp.en") || "Copy /tp command";
        const copiedTitle = translated("toolbar.copied.", locale) || labels.get("toolbar.copied.en") || "Copied!";
        for (const entry of matches) {
            const row = document.createElement("div");
            row.className = "control-map-search-row";

            const item = document.createElement("button");
            item.type = "button";
            item.className = "control-map-search-item";

            const nameSpan = document.createElement("span");
            nameSpan.className = "control-map-search-name";
            nameSpan.textContent = entry.label;

            const metaSpan = document.createElement("span");
            metaSpan.className = "control-map-search-meta";

            const coordsSpan = document.createElement("span");
            coordsSpan.className = "control-map-search-coords";
            coordsSpan.textContent = Math.round(entry.x) + ", " + Math.round(entry.z);

            const layerSpan = document.createElement("span");
            layerSpan.className = "control-map-search-layer";
            layerSpan.textContent = entry.layerName;

            metaSpan.append(coordsSpan, layerSpan);
            item.append(nameSpan, metaSpan);
            item.addEventListener("click", () => focusMarkerEntry(entry));

            const copyBtn = document.createElement("button");
            copyBtn.type = "button";
            copyBtn.className = "control-map-search-copy";
            copyBtn.title = copyTitle;
            copyBtn.setAttribute("aria-label", copyTitle);
            copyBtn.textContent = "TP";
            copyBtn.addEventListener("click", event => {
                event.stopPropagation();
                const cmd = "/tp " + Math.round(entry.x) + " " + Math.round(entry.y) + " " + Math.round(entry.z);
                copyTextToClipboard(cmd).then(() => {
                    copyBtn.textContent = "✓";
                    copyBtn.title = copiedTitle;
                    window.setTimeout(() => {
                        copyBtn.textContent = "TP";
                        copyBtn.title = copyTitle;
                    }, 1200);
                });
            });

            row.append(item, copyBtn);
            searchResults.append(row);
        }
    }

    function removeSearchControls() {
        if (searchButton || searchPanel) {
            toggleSearch(false);
            searchButton?.remove();
            searchPanel?.remove();
            searchButton = null;
            searchPanel = null;
            searchInput = null;
            searchFilters = null;
            searchResults = null;
            searchModuleFilter = "";
        }
    }

    function updateSearchWidget(locale) {
        if (labels.get("toolbar") !== "true" || !layerLabels.size) {
            removeSearchControls();
            return;
        }
        if (!searchButton || !searchPanel) {
            createSearchControls();
        }
        const toolbar = document.querySelector("#app .control-bar");
        if (toolbar && searchButton) {
            const anchor = layersButton && layersButton.parentElement === toolbar
                ? layersButton
                : toolbar.querySelector(":scope > .compass");
            const afterAnchor = anchor && Boolean(anchor.compareDocumentPosition(searchButton) & Node.DOCUMENT_POSITION_FOLLOWING);
            if (searchButton.parentElement !== toolbar || afterAnchor) {
                toolbar.insertBefore(searchButton, anchor);
            }
            const label = translated("toolbar.search.", locale) || labels.get("toolbar.search.en") || "Search markers";
            if (searchButton.title !== label) {
                searchButton.title = label;
                searchButton.setAttribute("aria-label", label);
            }
        }
        const app = themedAppRoot(toolbar);
        if (app && searchPanel && searchPanel.parentElement !== app) {
            app.append(searchPanel);
        }
        if (searchInput) {
            const placeholder = translated("toolbar.search-placeholder.", locale)
                || labels.get("toolbar.search-placeholder.en") || "Search towns, POIs, regions...";
            if (searchInput.placeholder !== placeholder) {
                searchInput.placeholder = placeholder;
                searchInput.setAttribute("aria-label", placeholder);
            }
        }
    }

    async function readSettings() {
        try {
            const response = await fetch(settingsUrl, {cache: "no-store"});
            if (!response.ok) {
                return;
            }
            const body = await response.text();
            if (body === settingsBody) {
                return;
            }
            settingsBody = body;
            appliedShapes = new WeakMap();
            appliedShapeLocales = new WeakMap();
            appliedPointLocales = new WeakMap();
            appliedPointSizes = new WeakMap();
            shapeLabelCache.clear();
            lastLayersSignature = "";
            searchEntriesCache = null;
            labels = new URLSearchParams(body);
            if (labels.get("toolbar") !== "true") {
                if (layersButton) {
                    toggleLayersDropdown(false);
                    layersButton.remove();
                    layersPanel?.remove();
                    layersButton = null;
                    layersPanel = null;
                }
                removeSearchControls();
            }
            layerLabels.clear();
            renderOrders.clear();
            pointSizes.clear();
            pointPathSizes.clear();
            for (const [key, label] of labels) {
                if (key.startsWith("layer.")) {
                    layerLabels.set(key.slice("layer.".length), label);
                } else if (key.startsWith("render-order.")) {
                    renderOrders.set(key.slice("render-order.".length), Number(label));
                } else if (key.startsWith("point-width.")) {
                    const type = key.slice("point-width.".length);
                    const entry = pointSizes.get(type) || {};
                    entry.width = Number(label);
                    pointSizes.set(type, entry);
                } else if (key.startsWith("point-height.")) {
                    const type = key.slice("point-height.".length);
                    const entry = pointSizes.get(type) || {};
                    entry.height = Number(label);
                    pointSizes.set(type, entry);
                } else if (key.startsWith("point-path-width.")) {
                    const iconPath = key.slice("point-path-width.".length);
                    const entry = pointPathSizes.get(iconPath) || {};
                    entry.width = Number(label);
                    pointPathSizes.set(iconPath, entry);
                } else if (key.startsWith("point-path-height.")) {
                    const iconPath = key.slice("point-path-height.".length);
                    const entry = pointPathSizes.get(iconPath) || {};
                    entry.height = Number(label);
                    pointPathSizes.set(iconPath, entry);
                }
            }
            if (labels.get("toolbar") === "true" && !layersButton) {
                createLayersControls();
            }
            updateControls();
        } catch {
            // BlueMap may be temporarily unavailable while it restarts.
        }
    }

    function markerSets() {
        return window.bluemap?.mapViewer?.markers?.markerSets;
    }

    function managedSets(sets) {
        return [...layerLabels.keys()].map(id => [id, sets?.get(id)])
            .filter(([, set]) => set && set.data?.toggleable !== false);
    }

    function translated(prefix, locale) {
        return labels.get(prefix + locale) || labels.get(prefix + locale.split("_")[0]);
    }

    function localizedLabel(id, locale) {
        return translated("label." + id + ".", locale) || layerLabels.get(id);
    }

    function currentLocale() {
        return (document.documentElement.lang || navigator.language || "").toLowerCase().replaceAll("-", "_");
    }

    function resolveModuleForSet(setId) {
        const mapped = labels.get("module-of." + setId) || labels.get("group-of." + setId);
        if (mapped) {
            return mapped;
        }
        for (const [moduleId, saved] of hiddenModules) {
            if (saved.has(setId)) {
                return moduleId;
            }
        }
        if (typeof setId === "string" && setId.startsWith("control-map.")) {
            const rest = setId.slice("control-map.".length);
            const dot = rest.indexOf(".");
            if (dot > 0) {
                return rest.slice(0, dot);
            }
        }
        return null;
    }

    function hideSetIfModuleHidden(setId, set) {
        if (!hiddenModules.size || !set || set.data?.toggleable === false || enforcedHiddenSetObjects.has(set)) {
            return false;
        }
        const moduleId = resolveModuleForSet(setId);
        if (!moduleId) {
            return false;
        }
        const saved = hiddenModules.get(moduleId);
        if (!saved) {
            return false;
        }
        let changed = false;
        if (!saved.has(setId)) {
            saved.set(setId, Boolean(set.visible));
            changed = true;
        }
        enforcedHiddenSetObjects.add(set);
        if (set.visible) {
            set.visible = false;
            persistNativeVisibility(setId, set, false);
        }
        return changed;
    }

    function hookMarkerSets(sets) {
        if (!sets || typeof sets.set !== "function" || hookedMarkerSetMaps.has(sets)) {
            return;
        }
        hookedMarkerSetMaps.add(sets);
        const originalSet = sets.set.bind(sets);
        sets.set = (id, markerSet) => {
            if (hideSetIfModuleHidden(id, markerSet)) {
                saveHiddenModules();
            }
            return originalSet(id, markerSet);
        };
    }

    function enforceHiddenModules(sets) {
        if (!hiddenModules.size || !sets) {
            return;
        }
        let changed = false;
        for (const [setId, set] of sets.entries()) {
            if (hideSetIfModuleHidden(setId, set)) {
                changed = true;
            }
        }
        if (changed) {
            saveHiddenModules();
        }
    }

    function ensureMapContainerObserver() {
        const container = document.getElementById("map-container");
        if (!container || container === observedMapContainer) {
            return;
        }
        if (mapContainerObserver) {
            mapContainerObserver.disconnect();
        }
        observedMapContainer = container;
        mapContainerObserver = new MutationObserver(records => {
            for (const record of records) {
                for (const node of record.addedNodes) {
                    if (!(node instanceof Element)) {
                        continue;
                    }
                    const tag = node.tagName;
                    if (tag === "IMG" || tag === "CANVAS" || tag === "SVG" || tag === "PATH" || tag === "BR") {
                        continue;
                    }
                    pendingPopupNodes.add(node);
                }
            }
            if (pendingPopupNodes.size && !popupFlushScheduled) {
                popupFlushScheduled = true;
                window.requestAnimationFrame(flushPendingPopups);
            }
        });
        mapContainerObserver.observe(container, {childList: true, subtree: true});
    }

    function updateControls() {
        ensureMapContainerObserver();
        const locale = currentLocale();
        const sets = markerSets();
        hookMarkerSets(sets);
        enforceHiddenModules(sets);
        for (const id of layerLabels.keys()) {
            const set = sets?.get(id);
            const label = localizedLabel(id, locale);
            if (!set) {
                continue;
            }
            if (set.data.label !== label) {
                set.data.label = label;
            }
            for (const marker of set.markers.values()) {
                if (marker.data.type === "shape" || marker.data.type === "extrude") {
                    if (marker.data.type === "shape") {
                        orderShape(marker, renderOrders.get(id));
                    }
                    localizeShape(marker, locale);
                } else if (marker.data.type === "poi") {
                    localizePoint(marker, locale);
                    sizePoint(marker);
                }
            }
        }
        if (layersButton) {
            const managed = managedSets(sets);
            const label = translated("toolbar.layers.", locale) || labels.get("toolbar.layers.en") || "ControlMap layers";
            updateLayersButton(managed, label);
            if (layersOpen) {
                renderLayersDropdown(locale, sets);
            }
        }
        updateGroupHeadings(locale);
        updateSearchWidget(locale);
    }

    function orderShape(marker, order) {
        if (!marker.fill?.material || !marker.border?.material || !Number.isFinite(order)) {
            return;
        }
        if (appliedShapes.get(marker) === order) {
            return;
        }
        marker.fill.renderOrder = order * 2;
        marker.border.renderOrder = order * 2 + 1;
        marker.fill.material.depthWrite = false;
        marker.border.material.depthWrite = false;
        appliedShapes.set(marker, order);
    }

    function resolvePopupLabel(popup, locale) {
        const language = locale.split("_")[0];
        const templates = [...popup.querySelectorAll(":scope > template[data-cm-locale]")];
        const template = templates.find(item => item.dataset.cmLocale === locale)
            || templates.find(item => item.dataset.cmLocale === language);
        const defaultNode = popup.querySelector(":scope > [data-cm-default]");
        return template?.dataset.cmLabel || defaultNode?.dataset.cmLabel || "";
    }

    function localizePoint(marker, locale) {
        const labelEl = marker.labelElement;
        if (!labelEl) {
            return;
        }
        const cached = appliedPointLocales.get(marker);
        if (cached && cached.locale === locale && cached.labelEl === labelEl && cached.popup && activeTemplates.has(cached.popup)) {
            if (cached.label && marker.data.label !== cached.label) {
                marker.data.label = cached.label;
                if (marker.iconElement) {
                    marker.iconElement.alt = cached.label;
                }
            }
            return;
        }
        const popup = labelEl.querySelector(popupSelector);
        if (!popup) {
            appliedPointLocales.set(marker, {locale, labelEl, popup: null, label: ""});
            return;
        }
        updatePopup(popup, locale);
        const text = resolvePopupLabel(popup, locale);
        if (text && marker.data.label !== text) {
            marker.data.label = text;
            if (marker.iconElement) {
                marker.iconElement.alt = text;
            }
        }
        appliedPointLocales.set(marker, {locale, labelEl, popup, label: text});
    }

    function resolvePointSize(marker, icon) {
        const markerId = marker.data?.id;
        if (typeof markerId === "string") {
            const parts = markerId.split(".");
            const type = parts.length >= 2 ? parts[parts.length - 2] : "";
            const byKey = pointSizes.get(type);
            if (byKey) {
                return byKey;
            }
        }
        const iconAddr = marker.data?.icon || icon.getAttribute("src") || "";
        if (iconAddr) {
            const cleanAddr = iconAddr.split(/[?#]/)[0];
            for (const [path, size] of pointPathSizes) {
                if (cleanAddr === path || cleanAddr.endsWith("/" + path)) {
                    return size;
                }
            }
        }
        return null;
    }

    function sizePoint(marker) {
        const icon = marker.iconElement;
        if (!icon) {
            return;
        }
        const iconAddr = marker.data?.icon || icon.getAttribute("src") || "";
        const prev = appliedPointSizes.get(icon);
        if (prev && prev.src === iconAddr) {
            return;
        }
        const size = resolvePointSize(marker, icon);
        icon.style.width = size?.width > 0 ? size.width + "px" : "";
        icon.style.height = size?.height > 0 ? size.height + "px" : "";
        icon.style.maxWidth = size && (size.width > 0 || size.height > 0) ? "none" : "";
        appliedPointSizes.set(icon, {size, src: iconAddr});
    }

    function extractShapeLabel(detail, locale) {
        const cacheKey = locale + "\0" + detail;
        if (shapeLabelCache.has(cacheKey)) {
            return shapeLabelCache.get(cacheKey);
        }
        const parsed = domParser.parseFromString(detail, "text/html");
        const popup = parsed.querySelector(popupSelector);
        const label = popup ? resolvePopupLabel(popup, locale) : "";
        if (shapeLabelCache.size > 2000) {
            shapeLabelCache.clear();
        }
        shapeLabelCache.set(cacheKey, label);
        return label;
    }

    function localizeShape(marker, locale) {
        const detail = marker.data?.detail;
        const cached = appliedShapeLocales.get(marker);
        if (cached && cached.locale === locale && cached.detail === detail) {
            if (cached.label && marker.data.label !== cached.label) {
                marker.data.label = cached.label;
            }
            return;
        }
        if (typeof detail !== "string" || !detail.includes("data-cm-label")) {
            appliedShapeLocales.set(marker, {locale, detail, label: ""});
            return;
        }
        const label = extractShapeLabel(detail, locale);
        if (label && marker.data.label !== label) {
            marker.data.label = label;
        }
        appliedShapeLocales.set(marker, {locale, detail, label});
    }

    function updateGroupHeadings(locale) {
        const sideMenu = document.querySelector(".side-menu");
        if (!sideMenu) {
            return;
        }
        const firstItems = new Map();
        for (const item of sideMenu.querySelectorAll(".marker-set[title]")) {
            if (layerLabels.has(item.title)) {
                item.dataset.cmSetId = item.title;
            }
            const setId = item.dataset.cmSetId ??= item.title;
            const localized = localizedLabel(setId, locale);
            if (localized && item.title !== localized) {
                item.title = localized;
            }
            const group = labels.get("group-of." + setId);
            if (group && !firstItems.has(group)) {
                firstItems.set(group, item);
            }
        }
        for (const [group, heading] of groupHeadings) {
            if (!firstItems.has(group)) {
                heading.remove();
            }
        }
        for (const [group, item] of firstItems) {
            if (!groupHeadings.has(group)) {
                const heading = document.createElement("div");
                heading.className = "control-map-layer-heading";
                heading.setAttribute("role", "heading");
                heading.setAttribute("aria-level", "3");
                groupHeadings.set(group, heading);
            }
            const heading = groupHeadings.get(group);
            const prefix = "group." + group + ".";
            const label = translated(prefix, locale) || labels.get(prefix + "en") || group;
            if (heading.textContent !== label) {
                heading.textContent = label;
            }
            if (item.previousElementSibling !== heading) {
                item.before(heading);
            }
        }
    }

    function updatePopup(popup, locale) {
        const language = locale.split("_")[0];
        const templates = [...popup.querySelectorAll(":scope > template[data-cm-locale]")];
        const template = templates.find(item => item.dataset.cmLocale === locale)
            || templates.find(item => item.dataset.cmLocale === language);
        const translation = (template?.hasAttribute("data-cm-fallback") ? null : template) ?? null;
        if (activeTemplates.has(popup) && activeTemplates.get(popup) === translation) {
            return;
        }

        const fallback = popup.querySelector(":scope > [data-cm-default]");
        const translatedNode = popup.querySelector(":scope > [data-cm-translated]");
        if (!fallback || !translatedNode) {
            return;
        }
        fallback.hidden = Boolean(translation);
        translatedNode.hidden = !translation;
        translatedNode.replaceChildren(...(translation ? [translation.content.cloneNode(true)] : []));
        activeTemplates.set(popup, translation);
    }

    function updateLayersButton(sets, label) {
        const toolbar = document.querySelector("#app .control-bar");
        if (!toolbar || !layersButton) {
            return;
        }

        const compass = toolbar.querySelector(":scope > .compass");
        const afterCompass = compass && Boolean(compass.compareDocumentPosition(layersButton) & Node.DOCUMENT_POSITION_FOLLOWING);
        if (layersButton.parentElement !== toolbar || afterCompass) {
            toolbar.insertBefore(layersButton, compass);
        }

        const app = themedAppRoot(toolbar);
        if (app && layersPanel && layersPanel.parentElement !== app) {
            app.append(layersPanel);
        }

        const safeLabel = label || "";
        if (layersButton.title !== safeLabel) {
            layersButton.title = safeLabel;
            layersButton.setAttribute("aria-label", safeLabel);
        }
        layersButton.disabled = !hiddenModules.size && !sets.length;
        const hasHidden = hiddenModules.size > 0;
        if (layersButton.dataset.hasHidden !== String(hasHidden)) {
            layersButton.dataset.hasHidden = String(hasHidden);
        }
        const expanded = String(layersOpen);
        if (layersButton.getAttribute("aria-expanded") !== expanded) {
            layersButton.setAttribute("aria-expanded", expanded);
        }
    }

    document.addEventListener("click", () => {
        if (layersOpen) {
            toggleLayersDropdown(false);
        }
        if (searchOpen) {
            toggleSearch(false);
        }
    });
    document.addEventListener("keydown", event => {
        if (event.key === "Escape") {
            if (layersOpen) {
                toggleLayersDropdown(false);
                layersButton?.focus();
            }
            if (searchOpen) {
                toggleSearch(false);
                searchButton?.focus();
            }
        }
    });
    window.addEventListener("resize", () => {
        if (layersOpen) {
            positionDropdown(layersPanel, layersButton);
        }
        if (searchOpen) {
            positionDropdown(searchPanel, searchButton);
        }
    });

    syncHiddenModulesToNativeStorage();
    const initialSets = markerSets();
    hookMarkerSets(initialSets);
    enforceHiddenModules(initialSets);

    readSettings();
    window.setInterval(() => {
        if (!document.hidden) {
            readSettings();
        }
    }, 60000);
    new MutationObserver(() => {
        updateControls();
        const locale = currentLocale();
        document.querySelectorAll(popupSelector).forEach(popup => updatePopup(popup, locale));
        if (searchOpen) {
            renderSearchResults();
        }
    }).observe(document.documentElement, {attributes: true, attributeFilter: ["lang"]});

    ensureMapContainerObserver();
    document.addEventListener("visibilitychange", () => {
        if (!document.hidden) {
            updateControls();
        }
    });
    window.setInterval(() => {
        if (!document.hidden) {
            updateControls();
        }
    }, 2000);
})();
