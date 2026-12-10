import { FleetMap, hasPosition, LEGEND, locationText, speedText, statusClass, vehicleKey, vehicleTitle } from '../map.js';
import { $, $$, badge, demoBadge, emptyHtml, errorHtml, esc, fmtAgo, fmtDateTime, fmtNumber, icon, label, toast } from '../ui.js';
import { pageHead } from './common.js';
import { pollLive, REFRESH_MS, sourceNotice } from './live-common.js';

const FILTERS = [
    ['', 'All'], ['MOVING', 'Moving'], ['IDLING', 'Idling'], ['PARKED', 'Parked'], ['OFFLINE', 'Offline'], ['UNKNOWN', 'Unknown'], ['NO_GPS', 'No GPS'],
];
const COUNT_KEY = { '': 'total', MOVING: 'moving', IDLING: 'idling', PARKED: 'parked', OFFLINE: 'offline', UNKNOWN: 'unknown', NO_GPS: 'noGps' };

export function render(container, { meta, params }) {
    container.innerHTML = `
      ${pageHead(meta)}
      <div data-notice></div>
      <div class="live-shell" data-live>
        <aside class="live-side" aria-label="Vehicles">
          <div class="live-side-head">
            <label class="input-icon"><span class="sr-only">Search vehicles</span>${icon('search')}
              <input class="input" type="search" data-q placeholder="Search vehicle, driver, device, location…"></label>
            <div class="chips" role="group" aria-label="Filter by status">
              ${FILTERS.map(([v, t]) => `<button type="button" class="chip${v ? '' : ' is-active'}" data-status="${v}" aria-pressed="${v ? 'false' : 'true'}">
                ${v ? `<span class="dot vdot ${v.toLowerCase()}"></span>` : ''}${t}<span class="count" data-count="${v}">0</span></button>`).join('')}
            </div>
          </div>
          <div class="live-list" data-list role="listbox" aria-label="Vehicles">${skeletonItems()}</div>
          <div class="live-foot"><span data-updated>Loading positions…</span><span data-countdown></span></div>
        </aside>
        <div class="live-map">
          <div class="map" data-map></div>
          <div class="map-tools">
            <button type="button" class="btn btn-icon" data-fit aria-label="Fit all vehicles" data-tooltip="Fit fleet">${icon('crosshair')}</button>
            <button type="button" class="btn btn-icon" data-focus aria-label="Focus selected vehicle" data-tooltip="Focus selected" disabled>${icon('locate-fixed')}</button>
            <button type="button" class="btn btn-icon" data-fullscreen aria-label="Full screen" data-tooltip="Full screen">${icon('maximize-2')}</button>
          </div>
          <div class="map-legend-float">${LEGEND}</div>
          <div data-panel></div>
        </div>
      </div>`;

    const live = $('[data-live]', container);
    const list = $('[data-list]', container);
    const panel = $('[data-panel]', container);
    let vehicles = [];
    let source = null;
    let status = '';
    let selected = params.get('vehicle') ? `v${params.get('vehicle')}` : null;
    let pendingFocus = Boolean(selected);
    let nextRefresh = Date.now() + REFRESH_MS;

    const map = new FleetMap($('[data-map]', container), {
        popups: false,
        onSelect: (key) => select(key, { pan: false, scroll: true }),
    });

    function matches(v) {
        const q = $('[data-q]', container).value.trim().toLowerCase();
        return (!status || v.status === status)
            && (!q || [vehicleTitle(v), v.name, v.driverName, v.address, v.deviceName].some((s) => s && s.toLowerCase().includes(q)));
    }

    function renderList() {
        if (!vehicles.length) {
            list.innerHTML = emptyHtml('Add vehicles and connect GPS devices to them (GPS Devices page) to track them here.', { title: 'No vehicles to show', iconName: 'satellite' });
            return;
        }
        const shown = vehicles.filter(matches);
        if (!shown.length) {
            list.innerHTML = emptyHtml('No vehicles match your search or filter.', { title: 'No matches', iconName: 'search' });
            return;
        }
        list.innerHTML = shown.map((v) => {
            const key = vehicleKey(v);
            return `<button type="button" class="live-item${key === selected ? ' is-selected' : ''}" data-key="${esc(key)}" role="option" aria-selected="${key === selected}">
              <span class="vdot ${statusClass(v)}" aria-hidden="true"></span>
              <span class="live-item-main">
                <span class="live-item-top"><strong>${esc(vehicleTitle(v))}${v.demo ? demoBadge() : ''}</strong><span>${v.status === 'MOVING' ? esc(speedText(v)) : esc(label(v.status))}</span></span>
                <span class="live-item-sub">${esc(v.driverName || 'No driver')} · ${esc(fmtAgo(v.lastFix || v.lastUpdate))}${v.positionStale ? ' · stale' : ''}</span>
                <span class="live-item-sub">${esc(locationText(v))}</span>
              </span></button>`;
        }).join('');
    }

    function renderPanel() {
        const v = vehicles.find((x) => vehicleKey(x) === selected);
        $('[data-focus]', container).disabled = !(v && hasPosition(v));
        if (!v) {
            panel.innerHTML = '';
            return;
        }
        panel.innerHTML = `<section class="vehicle-panel" aria-label="Selected vehicle">
            <div class="vehicle-panel-head">
              <span class="vmarker ${statusClass(v)}">${icon(v.status === 'MOVING' ? 'navigation' : 'truck')}</span>
              <div class="entity-text"><span class="entity-title">${esc(vehicleTitle(v))} ${v.demo ? demoBadge() : ''}</span>
                <span class="entity-sub">${esc(v.name && v.registrationNumber ? v.name : v.vehicleId ? 'Registered vehicle' : 'Traccar device (not registered)')}</span></div>
              <button type="button" class="btn btn-ghost btn-icon btn-sm" data-close-panel aria-label="Close">${icon('x')}</button>
            </div>
            <div class="stats">
              <div class="stat"><span>Status</span><strong>${badge(v.status)}</strong></div>
              <div class="stat"><span>Speed</span><strong>${esc(speedText(v))}</strong></div>
              <div class="stat"><span>Driver</span><strong>${esc(v.driverName || '—')}</strong></div>
              <div class="stat"><span>GPS device</span><strong>${esc(v.deviceName || (v.deviceId ? `Device ${v.deviceId}` : 'None'))}</strong></div>
              <div class="stat"><span>Last GPS update</span><strong title="${esc(fmtDateTime(v.lastFix || v.lastUpdate))}">${esc(fmtAgo(v.lastFix || v.lastUpdate))}</strong></div>
              <div class="stat"><span>Connection</span><strong>${v.connection ? badge(v.connection.toUpperCase(), { text: label(v.connection) }) : '—'}</strong></div>
              ${v.accuracy ? `<div class="stat"><span>Accuracy</span><strong>± ${esc(fmtNumber(v.accuracy))} m</strong></div>` : ''}
              ${v.ignition === null || v.ignition === undefined ? '' : `<div class="stat"><span>Ignition</span><strong>${v.ignition ? 'On' : 'Off'}</strong></div>`}
              ${v.batteryLevel === null || v.batteryLevel === undefined ? '' : `<div class="stat"><span>Battery</span><strong>${esc(fmtNumber(v.batteryLevel))}%</strong></div>`}
              ${v.batteryVoltage === null || v.batteryVoltage === undefined ? '' : `<div class="stat"><span>Battery voltage</span><strong>${esc(fmtNumber(v.batteryVoltage, 1))} V</strong></div>`}
              ${v.fuelLevel === null || v.fuelLevel === undefined ? '' : `<div class="stat"><span>Fuel sensor</span><strong>${esc(fmtNumber(v.fuelLevel, 1))}</strong></div>`}
            </div>
            ${v.positionStale ? `<p class="hint warn">${icon('triangle-alert')}The last GPS position is old${v.connection === 'online' ? ' although the device is online: it may have no GPS signal' : ''}.</p>` : ''}
            <div class="loc">${icon('map-pin')}<span>${esc(locationText(v))}${v.demo ? '<br><em>Simulated position — not real GPS data.</em>' : ''}</span></div>
            ${v.vehicleId || v.gpsDeviceId ? `<div class="vehicle-panel-foot">${v.gpsDeviceId ? `<a class="btn btn-sm" href="#/gps-device?id=${v.gpsDeviceId}">${icon('satellite')}Device</a>` : ''}${v.vehicleId ? `${v.demo ? '' : `<a class="btn btn-sm" href="#/history?vehicleId=${v.vehicleId}">${icon('history')}Route history</a>`}<a class="btn btn-sm" href="#/vehicle?id=${v.vehicleId}">${icon('truck')}Vehicle</a>` : ''}</div>` : ''}
          </section>`;
        $('[data-close-panel]', panel).addEventListener('click', () => select(null));
    }

    function select(key, { pan = true, scroll = false } = {}) {
        selected = key;
        map.select(key);
        if (key && pan) {
            const v = vehicles.find((x) => vehicleKey(x) === key);
            if (v && !hasPosition(v)) toast('This vehicle has not reported a position yet.', 'info');
            else map.focus(key, { popup: false });
        }
        $$('.live-item', list).forEach((el) => {
            const on = el.dataset.key === key;
            el.classList.toggle('is-selected', on);
            el.setAttribute('aria-selected', String(on));
            if (on && scroll) el.scrollIntoView({ block: 'nearest' });
        });
        renderPanel();
    }

    list.addEventListener('click', (e) => {
        const item = e.target.closest('.live-item');
        if (item) select(item.dataset.key);
    });
    list.addEventListener('keydown', (e) => {
        if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
        const items = $$('.live-item', list);
        const i = items.indexOf(document.activeElement);
        items[Math.max(0, Math.min(items.length - 1, i + (e.key === 'ArrowDown' ? 1 : -1)))]?.focus();
        e.preventDefault();
    });
    $('[data-q]', container).addEventListener('input', renderList);
    $$('[data-status]', container).forEach((chip) => chip.addEventListener('click', () => {
        status = chip.dataset.status;
        $$('[data-status]', container).forEach((c) => {
            c.classList.toggle('is-active', c === chip);
            c.setAttribute('aria-pressed', String(c === chip));
        });
        renderList();
    }));
    $('[data-fit]', container).addEventListener('click', () => {
        if (!map.fitAll()) toast('No vehicle positions to show yet.', 'info');
    });
    $('[data-focus]', container).addEventListener('click', () => selected && map.focus(selected, { popup: false }));
    const fsBtn = $('[data-fullscreen]', container);
    fsBtn.addEventListener('click', () => {
        if (document.fullscreenElement) document.exitFullscreen();
        else live.requestFullscreen?.().catch(() => toast('Full screen is not available in this browser.', 'info'));
    });
    const onFullscreen = () => {
        const on = document.fullscreenElement === live;
        fsBtn.innerHTML = icon(on ? 'minimize-2' : 'maximize-2');
        fsBtn.setAttribute('aria-label', on ? 'Exit full screen' : 'Full screen');
        fsBtn.setAttribute('data-tooltip', on ? 'Exit full screen' : 'Full screen');
        setTimeout(() => map.invalidate(), 150);
    };
    document.addEventListener('fullscreenchange', onFullscreen);

    const countdown = setInterval(() => {
        const s = Math.max(0, Math.round((nextRefresh - Date.now()) / 1000));
        $('[data-countdown]', container).textContent = document.hidden ? 'Paused' : `Next refresh in ${s}s`;
    }, 1000);

    const stop = pollLive((snapshot) => {
        nextRefresh = Date.now() + REFRESH_MS;
        source = snapshot.source;
        $('[data-notice]', container).innerHTML = sourceNotice(snapshot);
        live.dataset.source = source.toLowerCase();
        vehicles = snapshot.vehicles;
        for (const [value] of FILTERS) {
            $(`[data-count="${value}"]`, container).textContent = String(snapshot.counts[COUNT_KEY[value]] ?? 0);
        }
        map.update(vehicles);
        const withPosition = vehicles.filter(hasPosition).length;
        $('[data-updated]', container).textContent = `${withPosition} of ${vehicles.length} on map · ${new Date(snapshot.fetchedAt).toLocaleTimeString()}`;
        renderList();
        if (pendingFocus) {
            pendingFocus = false;
            if (vehicles.some((v) => vehicleKey(v) === selected)) select(selected, { scroll: true });
            else selected = null;
        } else {
            map.select(selected);
        }
        renderPanel();
    }, (err) => {
        nextRefresh = Date.now() + REFRESH_MS;
        list.innerHTML = errorHtml(err.message);
        $('[data-retry]', list)?.addEventListener('click', () => window.dispatchEvent(new HashChangeEvent('hashchange')));
        $('[data-updated]', container).textContent = 'Live data could not be loaded.';
    });

    return () => {
        stop();
        clearInterval(countdown);
        document.removeEventListener('fullscreenchange', onFullscreen);
        if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
        map.destroy();
    };
}

function skeletonItems() {
    return Array.from({ length: 6 }, () => '<div class="live-item"><span class="skeleton avatar-sk"></span><span class="live-item-main"><span class="skeleton text"></span><span class="skeleton text short"></span></span></div>').join('');
}
