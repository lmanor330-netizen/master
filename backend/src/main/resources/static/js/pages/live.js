import { FleetMap, LEGEND, locationText, vehicleKey, vehicleTitle } from '../map.js';
import { $, badge, emptyHtml, errorHtml, esc, fmtAgo, fmtNumber, loadingHtml, options } from '../ui.js';
import { pollLive, REFRESH_MS, showSourceBadge, sourceNotice } from './live-common.js';

export const title = ['Live Tracking', 'Real-time GPS positions from Traccar, refreshed every 15 seconds'];

export function render(container) {
    container.innerHTML = `
      <div data-notice></div>
      <div class="live-layout">
        <div class="panel">
          <div class="panel-head"><h2>Map</h2>${LEGEND}</div>
          <div class="map tall" data-map></div>
          <div class="map-meta"><span data-updated>Loading positions…</span><span data-countdown></span></div>
        </div>
        <div class="panel">
          <div class="toolbar">
            <label class="grow">Search<input type="search" data-q placeholder="Vehicle, driver…"></label>
            <label>Status<select data-status><option value="">All</option>
              ${options(['MOVING', 'PARKED', 'OFFLINE', 'UNKNOWN', 'NO_GPS']).map((o) => `<option value="${o.value}">${o.value === 'NO_GPS' ? 'No GPS' : o.label}</option>`).join('')}
            </select></label>
          </div>
          <div class="live-list" data-list>${loadingHtml('Loading vehicles…')}</div>
        </div>
      </div>`;

    const map = new FleetMap($('[data-map]', container));
    const list = $('[data-list]', container);
    let vehicles = [];
    let nextRefresh = Date.now() + REFRESH_MS;

    function renderList() {
        const q = $('[data-q]', container).value.trim().toLowerCase();
        const status = $('[data-status]', container).value;
        const shown = vehicles.filter((v) => (!status || v.status === status)
            && (!q || [vehicleTitle(v), v.name, v.driverName, v.address].some((s) => s && s.toLowerCase().includes(q))));
        if (!vehicles.length) {
            list.innerHTML = emptyHtml('No vehicles to show. Add vehicles or connect Traccar in Settings.', '🛰️');
            return;
        }
        if (!shown.length) {
            list.innerHTML = emptyHtml('No vehicles match your search.');
            return;
        }
        list.innerHTML = shown.map((v) => `<div class="live-item" data-key="${esc(vehicleKey(v))}" tabindex="0" role="button">
            <div class="row"><strong>${esc(vehicleTitle(v))}${v.demo ? '<span class="demo-tag">DEMO</span>' : ''}</strong>${badge(v.status)}</div>
            <div class="row"><small>${esc(v.driverName || 'No driver')}</small>
              <small>${v.speedKmh === null ? '' : `${fmtNumber(v.speedKmh)} km/h`}</small></div>
            <small>${esc(locationText(v))} · ${esc(fmtAgo(v.lastUpdate))}</small>
          </div>`).join('');
    }

    const focus = (e) => {
        const item = e.target.closest('.live-item');
        if (!item) return;
        if (!map.focus(item.dataset.key)) {
            item.querySelector('small:last-child').textContent = 'No position reported yet for this vehicle.';
        }
    };
    list.addEventListener('click', focus);
    list.addEventListener('keydown', (e) => { if (e.key === 'Enter') focus(e); });
    $('[data-q]', container).addEventListener('input', renderList);
    $('[data-status]', container).addEventListener('change', renderList);

    const countdown = setInterval(() => {
        const s = Math.max(0, Math.round((nextRefresh - Date.now()) / 1000));
        $('[data-countdown]', container).textContent = document.hidden ? 'paused' : `next refresh in ${s} s`;
    }, 1000);

    const stop = pollLive((snapshot) => {
        nextRefresh = Date.now() + REFRESH_MS;
        showSourceBadge(snapshot);
        $('[data-notice]', container).innerHTML = sourceNotice(snapshot);
        vehicles = snapshot.vehicles;
        map.update(vehicles);
        const withPosition = vehicles.filter((v) => v.latitude !== null).length;
        $('[data-updated]', container).textContent =
            `Updated ${new Date(snapshot.fetchedAt).toLocaleTimeString()} · ${withPosition} of ${vehicles.length} vehicles on the map`;
        renderList();
    }, (err) => {
        nextRefresh = Date.now() + REFRESH_MS;
        list.innerHTML = errorHtml(err.message);
        $('[data-retry]', list)?.addEventListener('click', () => window.dispatchEvent(new HashChangeEvent('hashchange')));
    });

    return () => {
        stop();
        clearInterval(countdown);
        map.destroy();
    };
}
