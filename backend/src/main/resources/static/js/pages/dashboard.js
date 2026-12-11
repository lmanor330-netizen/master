import { api } from '../api.js';
import { barChart, donutChart, legendHtml, monthLabel } from '../charts.js';
import { FleetMap, LEGEND, locationText, speedText, vehicleKey, vehicleTitle } from '../map.js';
import {
    $, $$, badge, cardHtml, change, deltaHtml, demoBadge, emptyHtml, errorHtml, esc, fmtAgo, fmtDateTime, fmtKm, fmtLitres, fmtMoney,
    fmtNumber, fmtPercent, icon, kpiHtml, rowState, setKpi, skeletonRows, state,
} from '../ui.js';
import { chartCard, chartSet, kpiRow, loadSummary, loadTrends, monthToDate, moneyCompact, pageHead } from './common.js';
import { pollLive, sourceNotice } from './live-common.js';

const FEED_ICONS = { TRIP: 'route', FUEL: 'fuel', EXPENSE: 'receipt', MAINTENANCE: 'wrench' };

export function render(container, { meta }) {
    const actions = `<a class="btn" href="#/live">${icon('map')}Live map</a>
        <a class="btn" href="#/reports">${icon('chart-column')}Reports</a>
        ${state.user.canEdit ? `<a class="btn btn-primary" href="#/trips">${icon('plus')}New trip</a>` : ''}`;

    container.innerHTML = `
      ${pageHead(meta, actions)}
      <div data-notice></div>
      <div data-onboarding></div>

      ${kpiRow([
        kpiHtml({ label: 'Total vehicles', key: 'total', iconName: 'truck', tone: 'info', loading: true, href: '#/vehicles' }),
        kpiHtml({ label: 'Moving', key: 'moving', iconName: 'navigation', tone: 'success', loading: true, href: '#/live' }),
        kpiHtml({ label: 'Parked', key: 'parked', iconName: 'circle-stop', tone: 'warning', loading: true, href: '#/live' }),
        kpiHtml({ label: 'Offline', key: 'offline', iconName: 'wifi-off', tone: 'error', loading: true, href: '#/live' }),
        kpiHtml({ label: 'Active drivers', key: 'drivers', iconName: 'users', tone: 'violet', loading: true, href: '#/drivers' }),
      ], 'data-live-kpis')}
      ${kpiRow([
        kpiHtml({ label: 'Ongoing trips', key: 'trips', iconName: 'route', tone: 'info', loading: true, href: '#/trips?status=IN_PROGRESS' }),
        kpiHtml({ label: 'Operating cost this month', key: 'cost', iconName: 'wallet', tone: 'neutral', loading: true, href: '#/expenses' }),
        kpiHtml({ label: 'Distance this month', key: 'distance', iconName: 'milestone', tone: 'success', loading: true, href: '#/reports' }),
        kpiHtml({ label: 'Maintenance due', key: 'due', iconName: 'calendar-clock', tone: 'warning', loading: true, href: '#/maintenance' }),
        kpiHtml({ label: 'Overdue services', key: 'overdue', iconName: 'triangle-alert', tone: 'error', loading: true, href: '#/maintenance' }),
      ], 'data-ops-kpis')}
      ${kpiRow([
        kpiHtml({ label: 'Idling', key: 'idling', iconName: 'hourglass', tone: 'info', loading: true, href: '#/live' }),
        kpiHtml({ label: 'Without GPS', key: 'nogps', iconName: 'satellite', tone: 'violet', loading: true, href: '#/gps-devices' }),
        kpiHtml({ label: 'Open alerts', key: 'alerts', iconName: 'bell-ring', tone: 'error', loading: true, href: '#/alerts?status=OPEN' }),
        kpiHtml({ label: 'Documents expiring', key: 'docs', iconName: 'file-badge', tone: 'warning', loading: true, href: '#/documents' }),
      ], 'data-watch-kpis')}
      <div data-ops-error></div>

      <div class="grid grid-main-side">
        ${chartCard('utilization', 'Fleet utilization', 'Share of vehicle-days with an active or completed trip', { iconName: 'chart-column', footer: '<span class="hint">* month to date</span>' })}
        ${cardHtml({ title: 'Vehicle status', subtitle: 'Live GPS status of every vehicle', iconName: 'chart-pie', body: '<div class="donut-wrap"><div class="chart" data-chart="status"></div><div data-status-legend></div></div>' })}
      </div>

      <div class="grid grid-2">
        ${chartCard('fuel', 'Fuel consumption', 'Litres purchased per month', { iconName: 'fuel' })}
        ${chartCard('costs', 'Operating cost trend', 'Fuel, expenses and maintenance per month', { iconName: 'wallet', footer: legendHtml([{ label: 'Fuel', cls: 's4' }, { label: 'Expenses', cls: 's1' }, { label: 'Maintenance', cls: 's5' }]) })}
      </div>

      <div class="grid grid-main-side">
        ${cardHtml({ title: 'Live map', iconName: 'map', attrs: 'data-map-card',
            actions: `<a class="btn btn-sm" href="#/live">${icon('maximize-2')}Open live tracking</a>`,
            bodyClass: 'flush dash-map', body: '<div class="map" data-map></div>',
            footer: `<div class="card-footer-row">${LEGEND}<span class="hint" data-updated>Loading positions…</span></div>` })}
        ${cardHtml({ title: 'Recent activity', iconName: 'activity', bodyClass: 'flush', body: `<ul class="feed" data-activity>${feedSkeleton()}</ul>` })}
      </div>

      <div class="grid grid-2">
        ${cardHtml({ title: 'Recent trips', iconName: 'route', bodyClass: 'flush', actions: `<a class="btn btn-sm btn-ghost" href="#/trips">View all${icon('chevron-right')}</a>`,
            body: `<div class="table-wrap"><table class="data compact"><thead><tr><th>Route</th><th>Vehicle</th><th>When</th><th>Status</th></tr></thead>
              <tbody data-trips>${skeletonRows(4, 5)}</tbody></table></div>` })}
        ${cardHtml({ title: 'Vehicle status', iconName: 'truck', bodyClass: 'flush', actions: `<a class="btn btn-sm btn-ghost" href="#/live">View map${icon('chevron-right')}</a>`,
            body: `<div class="table-wrap"><table class="data compact"><thead><tr><th>Vehicle</th><th>Driver</th><th>Speed</th><th>Status</th><th>Updated</th></tr></thead>
              <tbody data-vehicles>${skeletonRows(5, 5)}</tbody></table></div>` })}
      </div>`;

    const charts = chartSet();
    let statusChart = null;
    let alive = true;
    const map = new FleetMap($('[data-map]', container));
    const liveKpis = $('[data-live-kpis]', container);
    const opsKpis = $('[data-ops-kpis]', container);
    const watchKpis = $('[data-watch-kpis]', container);
    const has = (p) => (state.user.permissions || []).includes(p);
    const vehiclesBody = $('[data-vehicles]', container);

    // ---- Live data (15 s) ----
    const stop = pollLive((snapshot) => {
        $('[data-notice]', container).innerHTML = sourceNotice(snapshot);
        const c = snapshot.counts;
        const demo = snapshot.source === 'DEMO' ? ` ${demoBadge()}` : '';
        const pct = (n) => (c.total ? `${Math.round((n / c.total) * 100)}% of fleet${demo}` : 'No vehicles yet');
        setKpi(liveKpis, 'total', fmtNumber(c.total), c.noGps ? `${fmtNumber(c.noGps)} without GPS` : 'All GPS-linked');
        setKpi(liveKpis, 'moving', fmtNumber(c.moving), pct(c.moving));
        setKpi(liveKpis, 'parked', fmtNumber(c.parked), pct(c.parked));
        setKpi(liveKpis, 'offline', fmtNumber(c.offline), c.unknown ? `+ ${fmtNumber(c.unknown)} unknown` : pct(c.offline));
        setKpi(watchKpis, 'idling', fmtNumber(c.idling ?? 0), (c.idling ?? 0) ? 'Engine on, not moving' : 'Needs ignition-reporting devices');
        setKpi(watchKpis, 'nogps', fmtNumber(c.noGps), c.noGps ? 'Vehicles with no GPS device linked' : 'Every vehicle has a device');

        statusChart?.destroy();
        const segments = [
            { label: 'Moving', value: c.moving, cls: 's-moving' },
            { label: 'Idling', value: c.idling ?? 0, cls: 's-idling' },
            { label: 'Parked', value: c.parked, cls: 's-parked' },
            { label: 'Offline', value: c.offline, cls: 's-offline' },
            { label: 'Unknown', value: c.unknown, cls: 's-unknown' },
            { label: 'No GPS', value: c.noGps, cls: 's-nogps' },
        ];
        statusChart = donutChart($('[data-chart="status"]', container), {
            segments, center: fmtNumber(c.total), sub: 'vehicles', format: (v) => `${fmtNumber(v)} vehicle${v === 1 ? '' : 's'}`,
            empty: 'No vehicles yet',
        });
        $('[data-status-legend]', container).innerHTML = c.total ? legendHtml(segments.map((s) => ({ ...s, value: fmtNumber(s.value) })), 'donut-legend') : '';

        map.update(snapshot.vehicles);
        $('[data-updated]', container).textContent = `Updated ${new Date(snapshot.fetchedAt).toLocaleTimeString()} · refreshes every ${snapshot.refreshSeconds} s`;

        if (!snapshot.vehicles.length) {
            vehiclesBody.innerHTML = rowState(5, emptyHtml('Add vehicles or connect Traccar in Settings to see live status.', { title: 'No vehicles', iconName: 'truck' }));
            return;
        }
        const order = { MOVING: 0, PARKED: 1, OFFLINE: 2, UNKNOWN: 3, NO_GPS: 4 };
        const list = [...snapshot.vehicles].sort((a, b) => (order[a.status] ?? 9) - (order[b.status] ?? 9)).slice(0, 8);
        vehiclesBody.innerHTML = list.map((v) => `<tr>
            <td><strong>${esc(vehicleTitle(v))}</strong>${v.demo ? demoBadge() : ''}<div class="entity-sub truncate" title="${esc(locationText(v))}">${esc(locationText(v))}</div></td>
            <td>${esc(v.driverName || '—')}</td>
            <td class="nowrap">${esc(speedText(v))}</td>
            <td>${badge(v.status)}</td>
            <td class="nowrap muted">${esc(fmtAgo(v.lastUpdate))}</td></tr>`).join('')
            + (snapshot.vehicles.length > list.length ? `<tr><td colspan="5" class="muted">+ ${snapshot.vehicles.length - list.length} more on the <a href="#/live">live map</a></td></tr>` : '');
        vehiclesBody.dataset.keys = list.map(vehicleKey).join(',');
    }, (err) => {
        vehiclesBody.innerHTML = rowState(5, errorHtml(err.message));
        $('[data-retry]', vehiclesBody)?.addEventListener('click', () => window.dispatchEvent(new HashChangeEvent('hashchange')));
        $('[data-updated]', container).textContent = 'Live data could not be loaded.';
        ['total', 'moving', 'parked', 'offline'].forEach((k) => setKpi(liveKpis, k, '—', 'GPS unavailable'));
        ['idling', 'nogps'].forEach((k) => setKpi(watchKpis, k, '—', 'GPS unavailable'));
    });

    // ---- Alerts and expiring documents ----
    async function loadWatch() {
        if (has('GPS_VIEW')) {
            try {
                const [open, critical] = await Promise.all([api('/api/alerts?status=OPEN&size=1'), api('/api/alerts?status=OPEN&severity=CRITICAL&size=1')]);
                if (alive) setKpi(watchKpis, 'alerts', fmtNumber(open.total), critical.total ? `${fmtNumber(critical.total)} critical` : open.total ? 'None critical' : 'All clear');
            } catch {
                if (alive) setKpi(watchKpis, 'alerts', '—', 'Could not load');
            }
        } else {
            setKpi(watchKpis, 'alerts', '—', 'Not available for your role');
        }
        try {
            const docs = await api('/api/documents/expiring?days=30');
            const expired = docs.filter((d) => d.daysToExpiry < 0).length;
            if (alive) setKpi(watchKpis, 'docs', fmtNumber(docs.length), expired ? `${fmtNumber(expired)} already expired` : 'Within 30 days');
        } catch {
            if (alive) setKpi(watchKpis, 'docs', '—', 'Could not load');
        }
    }
    loadWatch();

    // ---- Getting-started checklist (administrators, until hidden) ----
    async function loadOnboarding() {
        const box = $('[data-onboarding]', container);
        if (!has('SETTINGS_MANAGE')) return;
        let list;
        try {
            list = await api('/api/organization/onboarding');
        } catch {
            return;
        }
        if (!alive || list.dismissed) return;
        const pct = Math.round((list.done / list.total) * 100);
        box.innerHTML = cardHtml({
            title: list.done === list.total ? 'You are all set' : 'Get started with FleetPro', iconName: 'rocket',
            subtitle: `${list.done} of ${list.total} steps done. Each step is checked from your real data.`,
            actions: `<button type="button" class="btn btn-sm btn-ghost" data-dismiss>${icon('x')}Hide checklist</button>`,
            attrs: 'data-checklist',
            body: `<div class="meter"><span class="w-${Math.round(pct / 5) * 5}"></span></div>
              <ol class="checklist">${list.steps.map((s) => `<li class="${s.done ? 'is-done' : ''}"><a href="${esc(s.link)}">
                <span class="check-mark">${icon(s.done ? 'circle-check' : 'circle')}</span>
                <span class="check-text"><strong>${esc(s.title)}</strong>${s.optional ? ' <span class="tag">Optional</span>' : ''}<span class="muted small">${esc(s.description)}</span></span>
                ${s.done ? '' : icon('chevron-right')}</a></li>`).join('')}</ol>`,
        });
        $('[data-dismiss]', box).addEventListener('click', async () => {
            try {
                await api('/api/organization/onboarding/dismiss', { method: 'POST' });
                box.innerHTML = '';
            } catch (err) {
                // keep it visible
            }
        });
    }
    loadOnboarding();

    // ---- Operations, trends and activity (on load and every minute) ----
    async function loadOps() {
        try {
            // Money and trend charts only for roles that may see finance; everyone gets the fleet counts.
            const finance = has('FINANCE_VIEW');
            const [summary, mtd, months] = await Promise.all([loadSummary(), finance ? monthToDate() : null, finance ? loadTrends() : null]);
            if (!alive) return;
            setKpi(liveKpis, 'drivers', fmtNumber(summary.drivers.active), `${fmtNumber(summary.drivers.assigned)} assigned to vehicles`);
            setKpi(opsKpis, 'trips', fmtNumber(summary.trips.inProgress), `${fmtNumber(summary.trips.planned)} planned`);
            if (finance) {
                const c = mtd.cur;
                const p = mtd.prev;
                setKpi(opsKpis, 'cost', fmtMoney(c.money.totalCost, { compact: true }), deltaHtml(change(c.money.totalCost, p.money.totalCost)) || 'Fuel + expenses + maintenance');
                setKpi(opsKpis, 'distance', fmtKm(c.util.distanceKm), deltaHtml(change(c.util.distanceKm, p.util.distanceKm), { higherIsGood: true }) || 'Completed trips, month to date');
            } else {
                setKpi(opsKpis, 'cost', '—', 'Not part of your role');
                setKpi(opsKpis, 'distance', '—', 'Not part of your role');
            }
            setKpi(opsKpis, 'due', fmtNumber(summary.maintenance.dueSoon), `${fmtNumber(summary.maintenance.scheduled)} scheduled in total`);
            setKpi(opsKpis, 'overdue', fmtNumber(summary.maintenance.overdue), summary.maintenance.overdue ? 'Needs attention' : 'Nothing overdue');
            $('[data-ops-error]', container).innerHTML = '';

            charts.destroy();
            if (!finance) {
                $$('[data-chart="utilization"], [data-chart="fuel"], [data-chart="costs"]', container).forEach((el) => {
                    el.innerHTML = emptyHtml('Trends with costs are shown to roles with finance access.', { iconName: 'lock' });
                });
                return;
            }
            const labels = months.map((m) => monthLabel(m.month) + (m.partial ? '*' : ''));
            charts.add(barChart($('[data-chart="utilization"]', container), {
                labels, series: [{ name: 'Utilization', values: months.map((m) => Number(m.utilizationPercent)), cls: 's1' }],
                format: (v) => fmtPercent(v, 1), axisFormat: (v) => `${v}%`, empty: 'Utilization appears once trips are recorded',
            }));
            charts.add(barChart($('[data-chart="fuel"]', container), {
                labels, series: [{ name: 'Fuel', values: months.map((m) => Number(m.fuelLitres)), cls: 's4' }],
                format: (v) => fmtLitres(v), empty: 'No fuel purchases recorded yet',
            }));
            charts.add(barChart($('[data-chart="costs"]', container), {
                labels, stacked: true,
                series: [
                    { name: 'Fuel', values: months.map((m) => Number(m.fuelCost)), cls: 's4' },
                    { name: 'Expenses', values: months.map((m) => Number(m.expenseCost)), cls: 's1' },
                    { name: 'Maintenance', values: months.map((m) => Number(m.maintenanceCost)), cls: 's5' },
                ],
                format: (v) => fmtMoney(v), axisFormat: moneyCompact, empty: 'No costs recorded yet',
            }));
        } catch (err) {
            if (!alive) return;
            $('[data-ops-error]', container).innerHTML = `<div class="alert error">${icon('circle-x')}<div>Fleet summary unavailable: ${esc(err.message)}</div></div>`;
        }
    }

    async function loadActivity() {
        const feed = $('[data-activity]', container);
        try {
            const items = await api('/api/analytics/activity', { query: { limit: 8 } });
            if (!alive) return;
            feed.innerHTML = items.length ? items.map((a) => `<li><a class="feed-link" href="${esc(a.link)}">
                <span class="feed-icon ${esc(a.type.toLowerCase())}">${icon(FEED_ICONS[a.type] || 'activity')}</span>
                <span class="feed-main"><span class="feed-title">${esc(a.title)}</span><span class="feed-sub">${esc(a.detail || '')}</span></span>
                <span class="feed-time">${esc(fmtAgo(a.at))}</span></a></li>`).join('')
                : `<li class="feed-empty">${emptyHtml('Trips, fuel, expenses and services you record will appear here.', { title: 'No activity yet', iconName: 'activity' })}</li>`;
        } catch (err) {
            if (!alive) return;
            feed.innerHTML = `<li class="feed-empty">${errorHtml(err.message)}</li>`;
            $('[data-retry]', feed)?.addEventListener('click', loadActivity);
        }
    }

    async function loadTrips() {
        const body = $('[data-trips]', container);
        try {
            const page = await api('/api/trips', { query: { size: 6, sort: 'id,desc' } });
            if (!alive) return;
            body.innerHTML = page.items.length ? page.items.map((t) => `<tr>
                <td><div class="route"><span class="route-stop from">${esc(t.source)}</span><span class="route-stop to">${esc(t.destination)}</span></div></td>
                <td><strong class="nowrap">${esc(t.vehicle.registrationNumber)}</strong><div class="entity-sub">${esc(t.driver?.name || 'No driver')}</div></td>
                <td class="nowrap">${esc(fmtDateTime(t.actualEnd || t.actualStart || t.plannedStart))}</td>
                <td>${badge(t.status)}</td></tr>`).join('')
                : rowState(4, emptyHtml('Plan your first trip on the Trips page.', { title: 'No trips yet', iconName: 'route' }));
        } catch (err) {
            if (!alive) return;
            body.innerHTML = rowState(4, errorHtml(err.message));
            $('[data-retry]', body)?.addEventListener('click', loadTrips);
        }
    }

    const refreshAll = () => {
        if (document.hidden) return;
        loadOps();
        loadActivity();
        loadTrips();
    };
    loadOps();
    loadActivity();
    loadTrips();
    const timer = setInterval(refreshAll, 60000);

    return () => {
        alive = false;
        stop();
        clearInterval(timer);
        charts.destroy();
        statusChart?.destroy();
        map.destroy();
    };
}

function feedSkeleton() {
    return Array.from({ length: 5 }, () => '<li><span class="skeleton avatar-sk"></span><span class="feed-main"><span class="skeleton text"></span><span class="skeleton text short"></span></span></li>').join('');
}
