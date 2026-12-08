import { api } from '../api.js';
import { FleetMap, LEGEND, locationText, vehicleTitle } from '../map.js';
import {
    $, badge, emptyHtml, errorHtml, esc, fmtAgo, fmtKm, fmtMoney, fmtNumber, loadingHtml, rowState,
} from '../ui.js';
import { pollLive, showSourceBadge, sourceNotice } from './live-common.js';

export const title = ['Fleet Overview', 'Monitor and manage your vehicles'];

export function render(container) {
    container.innerHTML = `
      <div data-notice></div>
      <div class="cards">
        <div class="card"><p>Total Vehicles</p><h2 class="blue" data-count="total">…</h2><small data-sub="total"></small></div>
        <div class="card"><p>Moving</p><h2 class="green" data-count="moving">…</h2></div>
        <div class="card"><p>Parked</p><h2 class="orange" data-count="parked">…</h2></div>
        <div class="card"><p>Offline</p><h2 class="red" data-count="offline">…</h2><small data-sub="offline"></small></div>
      </div>

      <div class="cards secondary" data-summary>
        <div class="card"><p>Active drivers</p><h2 class="blue" data-s="activeDrivers">…</h2></div>
        <div class="card"><p>Trips in progress</p><h2 class="purple" data-s="tripsInProgress">…</h2><small data-s="tripsPlanned"></small></div>
        <div class="card"><p>Services due (30 days)</p><h2 class="orange" data-s="servicesDue">…</h2><small data-s="servicesOverdue"></small></div>
        <div class="card"><p>Costs this month</p><h2 class="red" data-s="monthCost">…</h2><small data-s="monthDistance"></small></div>
      </div>
      <div data-summary-error></div>

      <div class="panel">
        <div class="panel-head"><h2>Live Tracking</h2>${LEGEND}</div>
        <div class="map" data-map></div>
        <div class="map-meta"><span data-updated>Loading positions…</span><a href="#/live">Open full map →</a></div>
      </div>

      <div class="panel">
        <h2>Vehicle Status</h2>
        <table>
          <thead><tr><th>Vehicle Number</th><th>Driver</th><th>Location</th><th>Speed</th><th>Status</th><th>Last update</th></tr></thead>
          <tbody data-rows>${rowState(6, loadingHtml('Loading vehicle status…'))}</tbody>
        </table>
      </div>`;

    const map = new FleetMap($('[data-map]', container));
    const rows = $('[data-rows]', container);

    const stop = pollLive((snapshot) => {
        showSourceBadge(snapshot);
        $('[data-notice]', container).innerHTML = sourceNotice(snapshot);
        const c = snapshot.counts;
        $('[data-count="total"]', container).textContent = fmtNumber(c.total);
        $('[data-count="moving"]', container).textContent = fmtNumber(c.moving);
        $('[data-count="parked"]', container).textContent = fmtNumber(c.parked);
        $('[data-count="offline"]', container).textContent = fmtNumber(c.offline);
        $('[data-sub="total"]', container).textContent = c.noGps ? `${c.noGps} without GPS device` : '';
        $('[data-sub="offline"]', container).textContent = c.unknown ? `+ ${c.unknown} unknown` : '';
        map.update(snapshot.vehicles);
        $('[data-updated]', container).textContent = `Updated ${new Date(snapshot.fetchedAt).toLocaleTimeString()} · refreshes every ${snapshot.refreshSeconds} s`;

        if (!snapshot.vehicles.length) {
            rows.innerHTML = rowState(6, emptyHtml('No vehicles yet. Add vehicles on the Vehicles page or connect Traccar in Settings.', '🚛'));
            return;
        }
        rows.innerHTML = snapshot.vehicles.map((v) => `<tr>
            <td><strong>${esc(vehicleTitle(v))}</strong>${v.demo ? '<span class="demo-tag">DEMO</span>' : ''}</td>
            <td>${esc(v.driverName || '—')}</td>
            <td>${esc(locationText(v))}</td>
            <td>${v.speedKmh === null ? '--' : `${fmtNumber(v.speedKmh)} km/h`}</td>
            <td>${badge(v.status)}</td>
            <td>${esc(fmtAgo(v.lastUpdate))}</td></tr>`).join('');
    }, (err) => {
        rows.innerHTML = rowState(6, errorHtml(err.message));
        $('[data-retry]', rows)?.addEventListener('click', () => window.dispatchEvent(new HashChangeEvent('hashchange')));
        $('[data-updated]', container).textContent = 'Live data could not be loaded.';
    });

    async function loadSummary() {
        try {
            const s = await api('/api/dashboard/summary');
            const set = (key, text) => { $(`[data-s="${key}"]`, container).textContent = text; };
            set('activeDrivers', fmtNumber(s.activeDrivers));
            set('tripsInProgress', fmtNumber(s.tripsInProgress));
            set('tripsPlanned', `${s.tripsPlanned} planned`);
            set('servicesDue', fmtNumber(s.servicesDue));
            set('servicesOverdue', s.servicesOverdue ? `${s.servicesOverdue} overdue` : 'none overdue');
            set('monthCost', fmtMoney(Number(s.monthFuelCost) + Number(s.monthExpenseCost) + Number(s.monthMaintenanceCost)));
            set('monthDistance', `${fmtKm(s.monthDistanceKm)} driven · fuel ${fmtMoney(s.monthFuelCost)}`);
            $('[data-summary-error]', container).innerHTML = '';
        } catch (err) {
            $('[data-summary-error]', container).innerHTML = `<div class="alert error">Fleet summary unavailable: ${esc(err.message)}</div>`;
        }
    }
    loadSummary();
    const summaryTimer = setInterval(() => { if (!document.hidden) loadSummary(); }, 60000);

    return () => {
        stop();
        clearInterval(summaryTimer);
        map.destroy();
    };
}
