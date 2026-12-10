// Trip profitability: revenue, every cost counted once, net profit and outstanding payments for a date range,
// per vehicle and per trip. All amounts are calculated on the server.
import { api } from '../api.js';
import { lookups, emptyRefs } from '../crud.js';
import {
    $, cardHtml, emptyHtml, errorHtml, esc, fmtDate, fmtKm, fmtMoney, fmtNumber, fmtPercent, kpiHtml, loadingHtml, monthStartIso, setKpi,
    todayIso, toast,
} from '../ui.js';
import { kpiRow, pageHead } from './common.js';

const money = (v) => (v === null || v === undefined ? '—' : fmtMoney(v));
const profitCell = (v) => `<span class="${Number(v) < 0 ? 'text-error' : 'text-success'}"><strong>${money(v)}</strong></span>`;

export async function render(container, { meta, params }) {
    let refs;
    try {
        refs = await lookups();
    } catch {
        refs = emptyRefs;
    }
    container.innerHTML = `${pageHead(meta)}
      <section class="card">
        <form class="toolbar" data-filters>
          <label class="field"><span>From</span><input class="input" type="date" name="from" value="${esc(params.get('from') || monthStartIso())}" required></label>
          <label class="field"><span>To</span><input class="input" type="date" name="to" value="${esc(params.get('to') || todayIso())}" required></label>
          <label class="field"><span>Vehicle</span><select class="select" name="vehicleId"><option value="">All vehicles</option>
            ${refs.vehicleOptions.map((o) => `<option value="${esc(o.value)}"${String(o.value) === params.get('vehicleId') ? ' selected' : ''}>${esc(o.label)}</option>`).join('')}</select></label>
          <button class="btn btn-primary" type="submit">Show</button>
          <button class="btn" type="button" data-print>Print</button>
        </form>
      </section>
      ${kpiRow([
        kpiHtml({ label: 'Revenue', key: 'revenue', iconName: 'banknote', tone: 'success', loading: true }),
        kpiHtml({ label: 'Total cost', key: 'cost', iconName: 'wallet', tone: 'warning', loading: true }),
        kpiHtml({ label: 'Net profit', key: 'profit', iconName: 'trending-up', tone: 'info', loading: true }),
        kpiHtml({ label: 'Outstanding from customers', key: 'outstanding', iconName: 'hourglass', tone: 'violet', loading: true }),
        kpiHtml({ label: 'Cost per km', key: 'perkm', iconName: 'milestone', tone: 'neutral', loading: true }),
      ], 'data-summary')}
      <p class="muted small">Each cost is counted once: costs typed on a trip, fuel bills, expenses and completed maintenance. Revenue counts completed trips. Fuel bills and expenses linked to a trip are part of the fuel and expense totals.</p>
      <div data-vehicles></div>
      <div data-trips></div>`;

    const form = $('[data-filters]', container);
    const kpiRoot = $('[data-summary]', container);
    let alive = true;

    async function load() {
        const q = Object.fromEntries(new FormData(form).entries());
        history.replaceState(null, '', `#/profitability?${new URLSearchParams(Object.entries(q).filter(([, v]) => v)).toString()}`);
        $('[data-vehicles]', container).innerHTML = loadingHtml();
        $('[data-trips]', container).innerHTML = '';
        try {
            const r = await api('/api/profitability', { query: q });
            if (!alive) return;
            const t = r.totals;
            setKpi(kpiRoot, 'revenue', fmtMoney(t.revenue, { compact: true }), `${fmtNumber(t.trips)} completed trip${t.trips === 1 ? '' : 's'}`);
            setKpi(kpiRoot, 'cost', fmtMoney(t.totalCost, { compact: true }), `Fuel ${fmtMoney(t.fuel, { compact: true })} · Expenses ${fmtMoney(t.expenses, { compact: true })}`);
            setKpi(kpiRoot, 'profit', fmtMoney(t.netProfit, { compact: true }), t.marginPercent == null ? 'No revenue in range' : `${fmtPercent(t.marginPercent, 1)} margin`);
            setKpi(kpiRoot, 'outstanding', fmtMoney(t.outstanding, { compact: true }), 'Revenue not yet received');
            setKpi(kpiRoot, 'perkm', t.costPerKm == null ? '—' : `${fmtMoney(t.costPerKm)}/km`, `${fmtKm(t.distanceKm)} driven on trips`);
            $('[data-vehicles]', container).innerHTML = cardHtml({
                title: 'By vehicle', iconName: 'truck', subtitle: `${fmtDate(r.from)} – ${fmtDate(r.to)}`,
                bodyClass: 'flush',
                body: r.vehicles.length ? `<div class="table-wrap"><table class="data"><thead><tr>
                    <th>Vehicle</th><th class="num">Trips</th><th class="num">Distance</th><th class="num">Revenue</th><th class="num">Trip costs</th>
                    <th class="num">Fuel</th><th class="num">Expenses</th><th class="num">Maintenance</th><th class="num">Net profit</th><th class="num">Cost/km</th><th class="num">Margin</th></tr></thead>
                    <tbody>${r.vehicles.map((v) => `<tr class="is-clickable" data-href="#/vehicle?id=${v.vehicle?.id}&tab=profit">
                      <td><strong>${esc(v.vehicle?.registrationNumber || '—')}</strong></td><td class="num">${fmtNumber(v.trips)}</td><td class="num">${fmtKm(v.distanceKm)}</td>
                      <td class="num">${money(v.revenue)}</td><td class="num">${money(v.tripCosts)}</td><td class="num">${money(v.fuel)}</td><td class="num">${money(v.expenses)}</td>
                      <td class="num">${money(v.maintenance)}</td><td class="num">${profitCell(v.netProfit)}</td><td class="num">${v.costPerKm == null ? '—' : fmtMoney(v.costPerKm)}</td>
                      <td class="num">${v.marginPercent == null ? '—' : fmtPercent(v.marginPercent, 1)}</td></tr>`).join('')}</tbody>
                    <tfoot><tr><td>Total</td><td class="num">${fmtNumber(t.trips)}</td><td class="num">${fmtKm(t.distanceKm)}</td><td class="num">${money(t.revenue)}</td>
                      <td class="num">${money(t.tripCosts)}</td><td class="num">${money(t.fuel)}</td><td class="num">${money(t.expenses)}</td><td class="num">${money(t.maintenance)}</td>
                      <td class="num">${profitCell(t.netProfit)}</td><td class="num">${t.costPerKm == null ? '—' : fmtMoney(t.costPerKm)}</td><td class="num">${t.marginPercent == null ? '—' : fmtPercent(t.marginPercent, 1)}</td></tr></tfoot>
                    </table></div>` : emptyHtml('No revenue or costs were recorded in this period.', { title: 'Nothing to show', iconName: 'indian-rupee' }),
            });
            $('[data-trips]', container).innerHTML = cardHtml({
                title: 'Completed trips', iconName: 'route', subtitle: 'Most profitable first', bodyClass: 'flush',
                body: r.trips.length ? `<div class="table-wrap"><table class="data"><thead><tr><th>Trip</th><th>Route</th><th>Customer</th><th>Vehicle</th>
                    <th class="num">Distance</th><th class="num">Revenue</th><th class="num">Costs</th><th class="num">Net profit</th><th class="num">Outstanding</th></tr></thead>
                    <tbody>${r.trips.map((x) => `<tr><td><span class="tag">#${x.id}</span><div class="entity-sub">${esc(fmtDate((x.end || x.start || '').slice(0, 10)))}</div></td>
                      <td>${esc(x.source)} → ${esc(x.destination)}</td><td>${esc(x.customerName || '—')}</td><td>${esc(x.vehicle?.registrationNumber || '')}</td>
                      <td class="num">${fmtKm(x.distanceKm)}${x.distanceSource === 'GPS' ? '<div class="entity-sub">GPS</div>' : ''}</td><td class="num">${money(x.profit.revenue)}</td>
                      <td class="num">${money(x.profit.totalCost)}</td><td class="num">${profitCell(x.profit.netProfit)}</td>
                      <td class="num">${Number(x.profit.outstanding) > 0 ? `<span class="text-warning">${money(x.profit.outstanding)}</span>` : '—'}</td></tr>`).join('')}</tbody></table></div>`
                    : emptyHtml('No trips were completed in this period.', { title: 'No completed trips', iconName: 'route' }),
            });
        } catch (err) {
            if (!alive) return;
            $('[data-vehicles]', container).innerHTML = errorHtml(err.message);
            kpiRoot.querySelectorAll('[data-value]').forEach((el) => { el.textContent = '—'; });
        }
    }

    form.addEventListener('submit', (e) => {
        e.preventDefault();
        if (form.reportValidity()) load();
    });
    $('[data-print]', container).addEventListener('click', () => window.print());
    container.addEventListener('click', (e) => {
        const row = e.target.closest('tr[data-href]');
        if (row) window.location.hash = row.dataset.href;
    });
    load().catch((err) => toast(err.message, 'error'));
    return () => { alive = false; };
}
