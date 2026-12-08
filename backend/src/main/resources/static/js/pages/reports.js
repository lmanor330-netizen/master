import { api, download } from '../api.js';
import { lookups } from '../crud.js';
import {
    $, badge, emptyHtml, errorHtml, esc, fmtDateTime, fmtKm, fmtMoney, fmtNumber, label, loadingHtml, monthStartIso,
    options, todayIso,
} from '../ui.js';

export const title = ['Reports', 'Utilization, trips, fuel and expenses — with CSV export'];

const REPORTS = {
    utilization: { label: 'Vehicle utilization', endpoint: '/api/reports/utilization', csv: '/api/reports/utilization.csv' },
    trips: { label: 'Trip report', endpoint: '/api/reports/trips', csv: '/api/reports/trips.csv' },
    fuel: { label: 'Fuel & expenses', endpoint: '/api/reports/fuel-expenses', csv: '/api/reports/fuel-expenses.csv' },
};

export async function render(container) {
    let vehicleOptions = [];
    try {
        vehicleOptions = (await lookups()).vehicleOptions;
    } catch {
        // the vehicle filter stays empty; reports still work for the whole fleet
    }
    let current = 'utilization';

    container.innerHTML = `
      <div class="tabs" role="tablist">
        ${Object.entries(REPORTS).map(([key, r]) => `<button type="button" role="tab" data-tab="${key}" class="${key === current ? 'active' : ''}">${esc(r.label)}</button>`).join('')}
      </div>
      <div class="panel">
        <form class="toolbar" data-filters>
          <label>From<input type="date" name="from" value="${monthStartIso()}" required></label>
          <label>To<input type="date" name="to" value="${todayIso()}" required></label>
          <label>Vehicle<select name="vehicleId"><option value="">All vehicles</option>
            ${vehicleOptions.map((o) => `<option value="${o.value}">${esc(o.label)}</option>`).join('')}</select></label>
          <label data-status-filter hidden>Trip status<select name="status"><option value="">All</option>
            ${options(['PLANNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED']).map((o) => `<option value="${o.value}">${o.label}</option>`).join('')}</select></label>
          <button type="submit" class="btn primary">Run report</button>
          <button type="button" class="btn" data-csv>⬇ Export CSV</button>
        </form>
        <div data-result>${loadingHtml('Running report…')}</div>
      </div>`;

    const form = $('[data-filters]', container);
    const result = $('[data-result]', container);
    const query = () => Object.fromEntries(new FormData(form).entries());

    async function run() {
        result.innerHTML = loadingHtml('Running report…');
        $('[data-status-filter]', container).hidden = current !== 'trips';
        const q = query();
        if (current !== 'trips') delete q.status;
        try {
            const data = await api(REPORTS[current].endpoint, { query: q });
            result.innerHTML = current === 'utilization' ? utilizationHtml(data) : current === 'trips' ? tripsHtml(data) : fuelHtml(data);
        } catch (err) {
            result.innerHTML = errorHtml(err.message);
            $('[data-retry]', result)?.addEventListener('click', run);
        }
    }

    form.addEventListener('submit', (e) => { e.preventDefault(); run(); });
    $('[data-csv]', container).addEventListener('click', () => {
        const q = query();
        if (current !== 'trips') delete q.status;
        download(REPORTS[current].csv, q);
    });
    container.querySelectorAll('[data-tab]').forEach((b) => b.addEventListener('click', () => {
        current = b.dataset.tab;
        container.querySelectorAll('[data-tab]').forEach((t) => t.classList.toggle('active', t === b));
        run();
    }));
    run();
    return () => {};
}

const rangeText = (r) => `${r.from} to ${r.to} (${r.days} day${r.days === 1 ? '' : 's'})`;

function utilizationHtml(d) {
    if (!d.rows.length) return emptyHtml('No vehicles registered yet.');
    const row = (r, name) => `<tr>
        <td>${name}</td><td class="num">${r.trips}</td><td class="num">${r.completedTrips}</td><td class="num">${fmtKm(r.distanceKm)}</td>
        <td class="num">${r.activeDays}</td>
        <td><progress max="100" value="${Number(r.utilizationPercent)}"></progress> ${fmtNumber(r.utilizationPercent, 1)}%</td>
        <td class="num">${fmtNumber(r.fuelLitres, 1)} L</td><td class="num">${fmtMoney(r.totalCost)}</td>
        <td class="num">${r.costPerKm === null ? '—' : fmtMoney(r.costPerKm)}</td><td class="num">${fmtMoney(r.revenue)}</td></tr>`;
    return `<p class="muted">${esc(rangeText(d.range))}. Utilization = days with an active or completed trip ÷ days in the period.
        Total cost = fuel + other expenses + completed maintenance.</p>
      <table><thead><tr><th>Vehicle</th><th class="num">Trips</th><th class="num">Completed</th><th class="num">Distance</th>
        <th class="num">Active days</th><th>Utilization</th><th class="num">Fuel</th><th class="num">Total cost</th>
        <th class="num">Cost / km</th><th class="num">Revenue</th></tr></thead>
      <tbody>${d.rows.map((r) => row(r, `<strong>${esc(r.vehicle.registrationNumber)}</strong>`)).join('')}</tbody>
      <tfoot>${row(d.totals, 'Fleet total')}</tfoot></table>`;
}

function tripsHtml(d) {
    const statusSummary = Object.entries(d.byStatus).map(([s, n]) => `${badge(s)} ${n}`).join(' &nbsp; ');
    if (!d.trips.length) return `<p class="muted">${esc(rangeText(d.range))}</p>${emptyHtml('No trips in this period.')}`;
    return `<p class="muted">${esc(rangeText(d.range))} · ${d.trips.length} trip(s) · ${statusSummary}</p>
      <div class="cards"><div class="card"><p>Completed distance</p><h2 class="blue">${fmtKm(d.totalDistanceKm)}</h2></div>
        <div class="card"><p>Completed revenue</p><h2 class="green">${fmtMoney(d.totalRevenue)}</h2></div></div>
      <table><thead><tr><th>#</th><th>Vehicle</th><th>Driver</th><th>Route</th><th>Start</th><th>End</th><th class="num">Distance</th><th class="num">Revenue</th><th>Status</th></tr></thead>
      <tbody>${d.trips.map((t) => `<tr><td>${t.id}</td><td>${esc(t.vehicle.registrationNumber)}</td><td>${esc(t.driver?.name || '—')}</td>
        <td>${esc(t.source)} → ${esc(t.destination)}</td><td>${esc(fmtDateTime(t.actualStart || t.plannedStart))}</td>
        <td>${esc(fmtDateTime(t.actualEnd))}</td><td class="num">${fmtKm(t.distanceKm)}</td>
        <td class="num">${t.revenue === null ? '—' : fmtMoney(t.revenue)}</td><td>${badge(t.status)}</td></tr>`).join('')}</tbody></table>`;
}

function fuelHtml(d) {
    if (!d.vehicles.length) return emptyHtml('No vehicles registered yet.');
    const row = (r, name) => `<tr><td>${name}</td><td class="num">${r.fuelEntries}</td><td class="num">${fmtNumber(r.fuelLitres, 2)} L</td>
        <td class="num">${fmtMoney(r.fuelCost)}</td><td class="num">${fmtMoney(r.averagePricePerLitre)}</td>
        <td class="num">${r.distanceKm === null ? '—' : fmtKm(r.distanceKm)}</td>
        <td class="num">${r.averageMileageKmPerLitre === null ? '—' : `${fmtNumber(r.averageMileageKmPerLitre, 2)} km/L`}</td>
        <td class="num">${fmtMoney(r.expenseCost)}</td><td class="num">${fmtMoney(r.maintenanceCost)}</td><td class="num"><strong>${fmtMoney(r.totalCost)}</strong></td></tr>`;
    const categories = Object.entries(d.expensesByCategory);
    return `<p class="muted">${esc(rangeText(d.range))}. Mileage needs at least two fill-ups of a vehicle in the period.</p>
      <table><thead><tr><th>Vehicle</th><th class="num">Fill-ups</th><th class="num">Fuel</th><th class="num">Fuel cost</th><th class="num">Avg price / L</th>
        <th class="num">Distance</th><th class="num">Avg mileage</th><th class="num">Other expenses</th><th class="num">Maintenance</th><th class="num">Total</th></tr></thead>
      <tbody>${d.vehicles.map((r) => row(r, `<strong>${esc(r.vehicle.registrationNumber)}</strong>`)).join('')}</tbody>
      <tfoot>${row(d.totals, 'Fleet total')}</tfoot></table>
      <div class="grid-2">
        <div><h3>Expenses by category</h3>${categories.length ? `<table><tbody>${categories.map(([c, a]) =>
            `<tr><td>${esc(label(c))}</td><td class="num">${fmtMoney(a)}</td></tr>`).join('')}</tbody></table>` : emptyHtml('No expenses in this period.')}</div>
        <div><h3>By month</h3>${d.months.length ? `<table><thead><tr><th>Month</th><th class="num">Fuel</th><th class="num">Expenses</th><th class="num">Maintenance</th></tr></thead>
          <tbody>${d.months.map((m) => `<tr><td>${esc(m.month)}</td><td class="num">${fmtMoney(m.fuelCost)}</td><td class="num">${fmtMoney(m.expenseCost)}</td>
          <td class="num">${fmtMoney(m.maintenanceCost)}</td></tr>`).join('')}</tbody></table>` : emptyHtml('No costs in this period.')}</div>
      </div>`;
}
