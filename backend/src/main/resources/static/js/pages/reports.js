import { api, download } from '../api.js';
import { barChart, donutChart, legendHtml } from '../charts.js';
import { lookups } from '../crud.js';
import {
    $, $$, badge, cardHtml, emptyHtml, errorHtml, esc, fmtDate, fmtDateTime, fmtKm, fmtLitres, fmtMoney, fmtNumber, fmtPercent, icon,
    isoDate, kpiHtml, label, loadingHtml, options, state, todayIso,
} from '../ui.js';
import { chartSet, kpiRow, moneyCompact, pageHead } from './common.js';

const REPORTS = {
    utilization: { label: 'Vehicle utilization', iconName: 'gauge', endpoint: '/api/reports/utilization', csv: '/api/reports/utilization.csv' },
    trips: { label: 'Trips', iconName: 'route', endpoint: '/api/reports/trips', csv: '/api/reports/trips.csv' },
    fuel: { label: 'Fuel & expenses', iconName: 'fuel', endpoint: '/api/reports/fuel-expenses', csv: '/api/reports/fuel-expenses.csv' },
    // Operational reports: one generic paged table, computed on the server.
    alerts: { label: 'Alerts', iconName: 'bell-ring', ops: true, perm: 'GPS_VIEW', status: ['Severity / state', [['', 'All'], ['OPEN', 'Still active'], ['CRITICAL', 'Critical'], ['WARNING', 'Warning'], ['INFO', 'Info']]] },
    'geofence-events': { label: 'Geofence events', iconName: 'hexagon', ops: true, perm: 'GPS_VIEW' },
    devices: { label: 'GPS device availability', iconName: 'satellite', ops: true, perm: 'GPS_VIEW', noPeriod: true, noVehicle: true,
        status: ['Connection', [['', 'All'], ['ONLINE', 'Online'], ['OFFLINE', 'Offline'], ['AWAITING_DATA', 'Awaiting data'], ['UNKNOWN', 'Unknown']]] },
    'vehicle-status': { label: 'Vehicle status', iconName: 'truck', ops: true, noPeriod: true, noVehicle: true,
        status: ['Vehicle status', [['', 'All'], ['ACTIVE', 'Active'], ['IN_MAINTENANCE', 'In maintenance'], ['INACTIVE', 'Inactive']]] },
    'driver-activity': { label: 'Driver activity', iconName: 'id-card', ops: true, noVehicle: true,
        status: ['Driver status', [['', 'All'], ['ACTIVE', 'Active'], ['ON_LEAVE', 'On leave'], ['INACTIVE', 'Inactive']]] },
    maintenance: { label: 'Maintenance', iconName: 'wrench', ops: true,
        status: ['Service status', [['', 'All'], ['COMPLETED', 'Completed'], ['SCHEDULED', 'Scheduled'], ['CANCELLED', 'Cancelled']]] },
    documents: { label: 'Document expiry', iconName: 'file-badge', ops: true, noVehicle: true, futureOnly: true,
        status: ['State', [['', 'All'], ['EXPIRED', 'Expired'], ['DUE_SOON', 'Due soon'], ['VALID', 'Valid']]] },
};
for (const [k, v] of Object.entries(REPORTS)) {
    if (v.ops) {
        v.endpoint = `/api/reports/ops/${k}`;
        v.csv = `/api/reports/ops/${k}.csv`;
    }
}

/** Date range presets: [key, label, () => [from, to]] */
const PRESETS = [
    ['month', 'This month', () => { const d = new Date(); return [isoDate(new Date(d.getFullYear(), d.getMonth(), 1)), todayIso()]; }],
    ['last-month', 'Last month', () => { const d = new Date(); return [isoDate(new Date(d.getFullYear(), d.getMonth() - 1, 1)), isoDate(new Date(d.getFullYear(), d.getMonth(), 0))]; }],
    ['30', 'Last 30 days', () => { const d = new Date(); return [isoDate(new Date(d.getFullYear(), d.getMonth(), d.getDate() - 29)), todayIso()]; }],
    ['90', 'Last 90 days', () => { const d = new Date(); return [isoDate(new Date(d.getFullYear(), d.getMonth(), d.getDate() - 89)), todayIso()]; }],
    ['ytd', 'Year to date', () => [`${new Date().getFullYear()}-01-01`, todayIso()]],
];

export async function render(container, { meta, params }) {
    const allowed = Object.fromEntries(Object.entries(REPORTS).filter(([, r]) => !r.perm || (state.user.permissions || []).includes(r.perm)));
    let vehicleOptions = [];
    try {
        vehicleOptions = (await lookups()).vehicleOptions;
    } catch {
        // the vehicle filter stays empty; reports still work for the whole fleet
    }
    let current = allowed[params.get('tab')] ? params.get('tab') : 'utilization';
    let opsPage = 0;
    const charts = chartSet();
    const [from0, to0] = PRESETS[0][2]();

    container.innerHTML = `
      ${pageHead(meta)}
      <div class="tabs tabs-wrap" role="tablist" aria-label="Report">
        ${Object.entries(allowed).map(([key, r]) => `<button type="button" role="tab" data-tab="${key}" aria-selected="${key === current}" class="${key === current ? 'is-active' : ''}">${icon(r.iconName)}${esc(r.label)}</button>`).join('')}
      </div>
      <section class="card">
        <form class="toolbar" data-filters novalidate>
          <div class="field"><span>Period</span><div class="segmented date-presets" role="group" aria-label="Period">
            ${PRESETS.map(([k, t]) => `<button type="button" data-preset="${k}" class="${k === 'month' ? 'is-active' : ''}">${t}</button>`).join('')}
          </div></div>
          <label class="field"><span>From</span><input class="input" type="date" name="from" value="${from0}" required></label>
          <label class="field"><span>To</span><input class="input" type="date" name="to" value="${to0}" required></label>
          <label class="field"><span>Vehicle</span><select class="select" name="vehicleId"><option value="">All vehicles</option>
            ${vehicleOptions.map((o) => `<option value="${o.value}">${esc(o.label)}</option>`).join('')}</select></label>
          <label class="field" data-status-filter hidden><span data-status-label>Trip status</span><select class="select" name="status"></select></label>
          <span class="spacer"></span>
          <button type="button" class="btn" data-print>${icon('printer')}Print</button>
          <button type="submit" class="btn btn-primary">${icon('refresh-cw')}Run report</button>
          <button type="button" class="btn" data-csv>${icon('download')}Export CSV</button>
        </form>
        <div data-form-error></div>
      </section>
      <div data-result class="report-result">${loadingHtml('Running report…')}</div>`;

    const form = $('[data-filters]', container);
    const result = $('[data-result]', container);
    let runId = 0;

    function query() {
        const q = Object.fromEntries(new FormData(form).entries());
        const def = REPORTS[current];
        if (current !== 'trips' && !def.status) delete q.status;
        if (def.noVehicle) delete q.vehicleId;
        if (def.noPeriod) {
            delete q.from;
            delete q.to;
        }
        if (def.futureOnly) delete q.from;
        return q;
    }

    function validate() {
        const { from, to } = Object.fromEntries(new FormData(form).entries());
        const errorBox = $('[data-form-error]', container);
        const def = REPORTS[current];
        if (!def.noPeriod && !def.futureOnly && (!from || !to || from > to)) {
            errorBox.innerHTML = `<div class="alert error card-alert">${icon('circle-x')}<div>Choose a valid period: the start date must be on or before the end date.</div></div>`;
            return false;
        }
        errorBox.innerHTML = '';
        return true;
    }

    async function run() {
        if (!validate()) return;
        const id = ++runId;
        charts.destroy();
        result.innerHTML = loadingHtml('Running report…');
        try {
            const def = REPORTS[current];
            const data = await api(def.endpoint, { query: def.ops ? { ...query(), page: opsPage, size: 50 } : query() });
            if (id !== runId) return;
            if (def.ops) opsTable(data);
            else if (current === 'utilization') utilization(data);
            else if (current === 'trips') trips(data);
            else fuel(data);
        } catch (err) {
            if (id !== runId) return;
            result.innerHTML = `<section class="card">${errorHtml(err.message)}</section>`;
            $('[data-retry]', result)?.addEventListener('click', run);
        }
    }

    // ---- Utilization ----
    function utilization(d) {
        if (!d.rows.length) {
            result.innerHTML = `<section class="card">${emptyHtml('Register vehicles to see utilization.', { title: 'No vehicles yet', iconName: 'truck' })}</section>`;
            return;
        }
        const t = d.totals;
        const row = (r, name) => `<tr>
            <td>${name}</td><td class="num">${r.trips}</td><td class="num">${r.completedTrips}</td><td class="num">${fmtKm(r.distanceKm)}</td>
            <td class="num">${r.activeDays}</td>
            <td><div class="progress-cell"><progress max="100" value="${Number(r.utilizationPercent)}"></progress><span>${fmtPercent(r.utilizationPercent, 1)}</span></div></td>
            <td class="num">${fmtLitres(r.fuelLitres)}</td><td class="num">${fmtMoney(r.totalCost)}</td>
            <td class="num">${r.costPerKm === null ? '—' : fmtMoney(r.costPerKm)}</td><td class="num">${fmtMoney(r.revenue)}</td></tr>`;
        const top = [...d.rows].sort((a, b) => Number(b.utilizationPercent) - Number(a.utilizationPercent)).slice(0, 12);
        result.innerHTML = `${rangeLine(d.range)}
          ${kpiRow([
            kpiHtml({ label: 'Fleet utilization', value: fmtPercent(t.utilizationPercent, 1), sub: 'Vehicle-days with trips', iconName: 'gauge', tone: 'info' }),
            kpiHtml({ label: 'Trips', value: fmtNumber(t.trips), sub: `${fmtNumber(t.completedTrips)} completed`, iconName: 'route', tone: 'success' }),
            kpiHtml({ label: 'Distance', value: fmtKm(t.distanceKm), sub: 'Completed trips', iconName: 'milestone', tone: 'violet' }),
            kpiHtml({ label: 'Total cost', value: fmtMoney(t.totalCost, { compact: true }), sub: t.costPerKm === null ? 'Fuel + expenses + maintenance' : `${fmtMoney(t.costPerKm)} per km`, iconName: 'wallet', tone: 'warning' }),
            kpiHtml({ label: 'Revenue', value: fmtMoney(t.revenue, { compact: true }), sub: 'Completed trips', iconName: 'banknote', tone: 'success' }),
          ])}
          <div class="grid grid-2">
            ${cardHtml({ title: 'Utilization by vehicle', iconName: 'chart-column', subtitle: top.length < d.rows.length ? `Top ${top.length} of ${d.rows.length}` : '', body: '<div class="chart" data-chart="util"></div>' })}
            ${cardHtml({ title: 'Cost vs revenue by vehicle', iconName: 'wallet', body: '<div class="chart" data-chart="cost"></div>', footer: legendHtml([{ label: 'Total cost', cls: 's4' }, { label: 'Revenue', cls: 's2' }]) })}
          </div>
          ${cardHtml({ title: 'Vehicle utilization', iconName: 'gauge', bodyClass: 'flush', subtitle: 'Utilization = days with an active or completed trip ÷ days in the period. Total cost = fuel + other expenses + completed maintenance.',
            body: `<div class="table-wrap"><table class="data"><thead><tr><th>Vehicle</th><th class="num">Trips</th><th class="num">Completed</th><th class="num">Distance</th>
              <th class="num">Active days</th><th>Utilization</th><th class="num">Fuel</th><th class="num">Total cost</th><th class="num">Cost / km</th><th class="num">Revenue</th></tr></thead>
              <tbody>${d.rows.map((r) => row(r, `<strong>${esc(r.vehicle.registrationNumber)}</strong>`)).join('')}</tbody>
              <tfoot>${row(t, 'Fleet total')}</tfoot></table></div>` })}`;
        charts.add(barChart($('[data-chart="util"]', result), {
            labels: top.map((r) => r.vehicle.registrationNumber), series: [{ name: 'Utilization', values: top.map((r) => Number(r.utilizationPercent)), cls: 's1' }],
            format: (v) => fmtPercent(v, 1), axisFormat: (v) => `${v}%`, empty: 'No trips in this period',
        }));
        charts.add(barChart($('[data-chart="cost"]', result), {
            labels: top.map((r) => r.vehicle.registrationNumber),
            series: [{ name: 'Total cost', values: top.map((r) => Number(r.totalCost)), cls: 's4' }, { name: 'Revenue', values: top.map((r) => Number(r.revenue)), cls: 's2' }],
            format: (v) => fmtMoney(v), axisFormat: moneyCompact, empty: 'No costs or revenue in this period',
        }));
    }

    // ---- Trips ----
    function trips(d) {
        const statuses = ['PLANNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED'];
        const segCls = { PLANNED: 's3', IN_PROGRESS: 's1', COMPLETED: 's2', CANCELLED: 's7' };
        const segments = statuses.map((s) => ({ label: label(s), value: Number(d.byStatus[s] || 0), cls: segCls[s] }));
        result.innerHTML = `${rangeLine(d.range)}
          ${kpiRow([
            kpiHtml({ label: 'Trips', value: fmtNumber(d.trips.length), sub: 'In this period', iconName: 'route', tone: 'info' }),
            kpiHtml({ label: 'Completed', value: fmtNumber(d.byStatus.COMPLETED || 0), sub: `${fmtNumber(d.byStatus.CANCELLED || 0)} cancelled`, iconName: 'circle-check', tone: 'success' }),
            kpiHtml({ label: 'Completed distance', value: fmtKm(d.totalDistanceKm), sub: 'Completed trips', iconName: 'milestone', tone: 'violet' }),
            kpiHtml({ label: 'Completed revenue', value: fmtMoney(d.totalRevenue, { compact: true }), sub: 'Completed trips', iconName: 'banknote', tone: 'success' }),
          ])}
          <div class="grid grid-side-main">
            ${cardHtml({ title: 'Trips by status', iconName: 'chart-pie', body: '<div class="donut-wrap"><div class="chart" data-chart="status"></div><div data-legend></div></div>' })}
            ${cardHtml({ title: 'Trip list', iconName: 'route', bodyClass: 'flush', body: d.trips.length ? `<div class="table-wrap scroll-y"><table class="data compact"><thead><tr><th>#</th><th>Route</th><th>Vehicle</th><th>Start</th><th>End</th><th class="num">Distance</th><th class="num">Revenue</th><th>Status</th></tr></thead>
              <tbody>${d.trips.map((t) => `<tr><td><span class="tag">#${t.id}</span></td>
                <td><div class="route"><span class="route-stop from">${esc(t.source)}</span><span class="route-stop to">${esc(t.destination)}</span></div></td>
                <td><strong>${esc(t.vehicle.registrationNumber)}</strong><div class="entity-sub">${esc(t.driver?.name || '')}</div></td>
                <td class="nowrap">${esc(fmtDateTime(t.actualStart || t.plannedStart))}</td><td class="nowrap">${esc(fmtDateTime(t.actualEnd))}</td>
                <td class="num">${fmtKm(t.distanceKm)}</td><td class="num">${t.revenue === null ? '—' : fmtMoney(t.revenue)}</td><td>${badge(t.status)}</td></tr>`).join('')}</tbody></table></div>`
                : emptyHtml('No trips in this period.', { title: 'No trips', iconName: 'route' }) })}
          </div>`;
        charts.add(donutChart($('[data-chart="status"]', result), { segments, center: fmtNumber(d.trips.length), sub: 'trips', empty: 'No trips in this period' }));
        $('[data-legend]', result).innerHTML = d.trips.length ? legendHtml(segments.map((s) => ({ ...s, value: fmtNumber(s.value) })), 'donut-legend') : '';
    }

    // ---- Fuel & expenses ----
    function fuel(d) {
        if (!d.vehicles.length) {
            result.innerHTML = `<section class="card">${emptyHtml('Register vehicles to see fuel and expense reports.', { title: 'No vehicles yet', iconName: 'truck' })}</section>`;
            return;
        }
        const t = d.totals;
        const row = (r, name) => `<tr><td>${name}</td><td class="num">${r.fuelEntries}</td><td class="num">${fmtLitres(r.fuelLitres)}</td>
            <td class="num">${fmtMoney(r.fuelCost)}</td><td class="num">${fmtMoney(r.averagePricePerLitre)}</td>
            <td class="num">${r.distanceKm === null ? '—' : fmtKm(r.distanceKm)}</td>
            <td class="num">${r.averageMileageKmPerLitre === null ? '—' : `${fmtNumber(r.averageMileageKmPerLitre, 2)} km/L`}</td>
            <td class="num">${fmtMoney(r.expenseCost)}</td><td class="num">${fmtMoney(r.maintenanceCost)}</td><td class="num"><strong>${fmtMoney(r.totalCost)}</strong></td></tr>`;
        const cats = Object.entries(d.expensesByCategory).map(([k, v]) => [k, Number(v)]).filter(([, v]) => v > 0).sort((a, b) => b[1] - a[1]);
        const segments = cats.slice(0, 6).map(([k, v], i) => ({ label: label(k), value: v, cls: `s${i + 1}` }));
        const rest = cats.slice(6).reduce((s, [, v]) => s + v, 0);
        if (rest > 0) segments.push({ label: 'Other categories', value: rest, cls: 's7' });
        result.innerHTML = `${rangeLine(d.range)}
          ${kpiRow([
            kpiHtml({ label: 'Total cost', value: fmtMoney(t.totalCost, { compact: true }), sub: 'Fuel + expenses + maintenance', iconName: 'wallet', tone: 'warning' }),
            kpiHtml({ label: 'Fuel', value: fmtMoney(t.fuelCost, { compact: true }), sub: `${fmtLitres(t.fuelLitres)} · ${fmtNumber(t.fuelEntries)} fill-ups`, iconName: 'fuel', tone: 'info' }),
            kpiHtml({ label: 'Average mileage', value: t.averageMileageKmPerLitre === null ? '—' : `${fmtNumber(t.averageMileageKmPerLitre, 2)} km/L`, sub: `${fmtMoney(t.averagePricePerLitre)} per litre`, iconName: 'gauge', tone: 'success' }),
            kpiHtml({ label: 'Expenses', value: fmtMoney(t.expenseCost, { compact: true }), sub: 'Excluding fuel', iconName: 'receipt', tone: 'violet' }),
            kpiHtml({ label: 'Maintenance', value: fmtMoney(t.maintenanceCost, { compact: true }), sub: 'Completed services', iconName: 'wrench', tone: 'neutral' }),
          ])}
          <div class="grid grid-main-side">
            ${cardHtml({ title: 'Cost by month', iconName: 'chart-column', body: '<div class="chart" data-chart="months"></div>', footer: legendHtml([{ label: 'Fuel', cls: 's4' }, { label: 'Expenses', cls: 's1' }, { label: 'Maintenance', cls: 's5' }]) })}
            ${cardHtml({ title: 'Expenses by category', iconName: 'chart-pie', body: '<div class="donut-wrap stacked"><div class="chart" data-chart="cats"></div><div data-legend></div></div>' })}
          </div>
          ${cardHtml({ title: 'Fuel & expenses by vehicle', iconName: 'fuel', bodyClass: 'flush', subtitle: 'Mileage needs at least two fill-ups of a vehicle in the period.',
            body: `<div class="table-wrap"><table class="data"><thead><tr><th>Vehicle</th><th class="num">Fill-ups</th><th class="num">Fuel</th><th class="num">Fuel cost</th><th class="num">Avg price / L</th>
              <th class="num">Distance</th><th class="num">Avg mileage</th><th class="num">Other expenses</th><th class="num">Maintenance</th><th class="num">Total</th></tr></thead>
              <tbody>${d.vehicles.map((r) => row(r, `<strong>${esc(r.vehicle.registrationNumber)}</strong>`)).join('')}</tbody>
              <tfoot>${row(t, 'Fleet total')}</tfoot></table></div>` })}`;
        charts.add(barChart($('[data-chart="months"]', result), {
            labels: d.months.map((m) => m.month), stacked: true,
            series: [
                { name: 'Fuel', values: d.months.map((m) => Number(m.fuelCost)), cls: 's4' },
                { name: 'Expenses', values: d.months.map((m) => Number(m.expenseCost)), cls: 's1' },
                { name: 'Maintenance', values: d.months.map((m) => Number(m.maintenanceCost)), cls: 's5' },
            ],
            format: (v) => fmtMoney(v), axisFormat: moneyCompact, empty: 'No costs in this period',
        }));
        charts.add(donutChart($('[data-chart="cats"]', result), {
            segments, center: fmtMoney(t.expenseCost, { compact: true }), sub: 'expenses', format: (v) => fmtMoney(v), empty: 'No expenses in this period',
        }));
        $('[data-legend]', result).innerHTML = segments.length ? legendHtml(segments.map((s) => ({ ...s, value: fmtMoney(s.value) })), 'donut-legend') : '';
    }

    // ---- Operational reports (generic table) ----
    function cell(v, type) {
        if (v === null || v === undefined || v === '') return '<span class="muted">—</span>';
        if (type === 'datetime') return esc(fmtDateTime(v));
        if (type === 'date') return esc(fmtDate(v));
        if (type === 'number') return fmtNumber(v);
        if (type === 'money') return esc(fmtMoney(v));
        if (type === 'enum') return badge(v);
        if (type === 'mono') return `<span class="mono">${esc(v)}</span>`;
        return esc(v);
    }
    function opsTable(d) {
        const def = REPORTS[current];
        const pages = Math.max(1, Math.ceil(d.total / d.size));
        let note = '';
        if (current === 'devices') note = `${fmtNumber(d.summary?.[0] ?? 0)} device(s) have not communicated in the last 24 hours (or never). Times come from the last device synchronisation.`;
        if (current === 'vehicle-status') note = `${fmtNumber(d.summary?.[0] ?? 0)} active · ${fmtNumber(d.summary?.[1] ?? 0)} in maintenance · ${fmtNumber(d.summary?.[2] ?? 0)} inactive. GPS contact times come from the last device synchronisation.`;
        if (current === 'driver-activity') note = 'Trips are counted by their start time (or planned start). Distance and revenue count completed trips only.';
        if (current === 'maintenance' && d.summary) note = `Completed service cost in this period: ${esc(fmtMoney(d.summary[0]))}.`;
        if (current === 'documents') note = `${fmtNumber(d.summary?.[0] ?? 0)} document(s) already expired. Shows documents expiring up to ${esc(fmtDate(d.to))}.`;
        if (current === 'geofence-events') note = 'Entries and exits detected from real GPS positions for geofences with alerts turned on.';
        result.innerHTML = `<section class="card">
            <div class="card-header"><div><div class="card-title">${icon(def.iconName)}${esc(d.title)}</div>
              ${d.from && !def.futureOnly ? rangeLine({ from: d.from, to: d.to, days: Math.round((new Date(d.to) - new Date(d.from)) / 864e5) + 1 }) : ''}
              ${note ? `<p class="muted small">${note}</p>` : ''}</div></div>
            ${d.rows.length ? `<div class="table-wrap"><table class="data compact"><thead><tr>${d.columns.map((c) => `<th class="${c.type === 'number' || c.type === 'money' ? 'num' : ''}">${esc(c.label)}</th>`).join('')}</tr></thead>
              <tbody>${d.rows.map((row) => `<tr>${row.map((v, i) => `<td class="${d.columns[i].type === 'number' || d.columns[i].type === 'money' ? 'num' : ''}">${cell(v, d.columns[i].type)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>
              <div class="pagination full-width"><span class="muted">${fmtNumber(d.total)} row${d.total === 1 ? '' : 's'}</span><span class="pager-buttons">
                <button type="button" class="btn btn-sm" data-prev ${d.page === 0 ? 'disabled' : ''}>${icon('chevron-left')}Previous</button>
                <span class="muted">Page ${d.page + 1} of ${pages}</span>
                <button type="button" class="btn btn-sm" data-next ${d.page + 1 >= pages ? 'disabled' : ''}>Next${icon('chevron-right')}</button></span></div>`
            : emptyHtml('Nothing in this report for the chosen filters.', { iconName: def.iconName })}
          </section>`;
        $('[data-prev]', result)?.addEventListener('click', () => { opsPage--; run(); });
        $('[data-next]', result)?.addEventListener('click', () => { opsPage++; run(); });
    }

    function configureFilters() {
        const def = REPORTS[current];
        const statusBox = $('[data-status-filter]', container);
        const statusDef = current === 'trips' ? ['Trip status', [['', 'All'], ...options(['PLANNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED']).map((o) => [o.value, o.label])]] : def.status;
        statusBox.hidden = !statusDef;
        if (statusDef) {
            $('[data-status-label]', container).textContent = statusDef[0];
            form.status.innerHTML = statusDef[1].map(([v, l]) => `<option value="${v}">${esc(l)}</option>`).join('');
        }
        form.vehicleId.closest('.field').hidden = Boolean(def.noVehicle);
        const hidePeriod = Boolean(def.noPeriod);
        $('.date-presets', form).closest('.field').hidden = hidePeriod || Boolean(def.futureOnly);
        form.from.closest('.field').hidden = hidePeriod || Boolean(def.futureOnly);
        form.to.closest('.field').hidden = hidePeriod;
        $('span', form.to.closest('.field')).textContent = def.futureOnly ? 'Expiring up to' : 'To';
        if (def.futureOnly) {
            const d = new Date();
            form.to.value = isoDate(new Date(d.getFullYear(), d.getMonth(), d.getDate() + 60));
        }
    }

    // ---- Events ----
    form.addEventListener('submit', (e) => {
        e.preventDefault();
        opsPage = 0;
        run();
    });
    $('[data-print]', container).addEventListener('click', () => window.print());
    $$('[data-preset]', form).forEach((b) => b.addEventListener('click', () => {
        opsPage = 0;
        const [from, to] = PRESETS.find((p) => p[0] === b.dataset.preset)[2]();
        form.from.value = from;
        form.to.value = to;
        $$('[data-preset]', form).forEach((x) => x.classList.toggle('is-active', x === b));
        run();
    }));
    for (const input of [form.from, form.to]) {
        input.addEventListener('change', () => $$('[data-preset]', form).forEach((x) => x.classList.remove('is-active')));
    }
    form.vehicleId.addEventListener('change', () => { opsPage = 0; run(); });
    form.status.addEventListener('change', () => { opsPage = 0; run(); });
    $('[data-csv]', container).addEventListener('click', () => {
        if (validate()) download(REPORTS[current].csv, query());
    });
    $$('[data-tab]', container).forEach((b) => b.addEventListener('click', () => {
        current = b.dataset.tab;
        opsPage = 0;
        $$('[data-tab]', container).forEach((t) => {
            t.classList.toggle('is-active', t === b);
            t.setAttribute('aria-selected', String(t === b));
        });
        history.replaceState(null, '', `#/reports?tab=${current}`);
        configureFilters();
        run();
    }));
    configureFilters();
    run();
    return () => charts.destroy();
}

const rangeLine = (r) => `<p class="range-line">${icon('calendar', { size: 14 })} ${esc(fmtDate(r.from))} – ${esc(fmtDate(r.to))} · ${r.days} day${r.days === 1 ? '' : 's'}</p>`;
