// One vehicle: overview, trips, fuel, expenses, maintenance, documents, GPS, profitability and driver history.
import { api, buildUrl } from '../api.js';
import { can } from '../crud.js';
import { hasPosition, locationText, speedText } from '../map.js';
import {
    $, $$, badge, cardHtml, demoBadge, emptyHtml, errorHtml, esc, fmtAgo, fmtDate, fmtDateTime, fmtKm, fmtLitres, fmtMoney, fmtNumber,
    fmtPercent, icon, label, loadingHtml, monthStartIso, todayIso,
} from '../ui.js';
import { liveByVehicle } from './common.js';
import { addDocumentDialog, documentDrawer, expiryHtml, fileLink } from './documents.js';

const TABS = [
    ['overview', 'Overview', 'truck'],
    ['trips', 'Trips', 'route'],
    ['fuel', 'Fuel', 'fuel'],
    ['expenses', 'Expenses', 'receipt'],
    ['maintenance', 'Maintenance', 'wrench'],
    ['documents', 'Documents', 'folder-open'],
    ['gps', 'GPS', 'satellite'],
    ['profit', 'Profitability', 'indian-rupee'],
    ['drivers', 'Driver history', 'users'],
];

/** Small read-only table: columns = [[header, render(item), className]]. */
export function miniTable(columns, items, empty) {
    if (!items.length) return emptyHtml(empty, { iconName: 'package' });
    return `<div class="table-wrap"><table class="data compact"><thead><tr>${columns.map(([h, , c]) => `<th class="${c || ''}">${esc(h)}</th>`).join('')}</tr></thead>
      <tbody>${items.map((it) => `<tr>${columns.map(([, r, c]) => `<td class="${c || ''}">${r(it)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;
}

const kv = (rows) => `<dl class="kv">${rows.filter(([, v]) => v !== null && v !== undefined && v !== '').map(([k, v]) => `<dt>${esc(k)}</dt><dd>${v}</dd>`).join('') || '<dt>—</dt><dd></dd>'}</dl>`;
const more = (href, text) => `<p class="small"><a class="link" href="${esc(href)}">${esc(text)} ${icon('chevron-right', { size: 14 })}</a></p>`;

export async function render(container, { params }) {
    const id = Number(params.get('id'));
    let v;
    try {
        v = await api(`/api/vehicles/${id}`);
    } catch (err) {
        container.innerHTML = errorHtml(err.message);
        return undefined;
    }
    let current = TABS.some(([k]) => k === params.get('tab')) ? params.get('tab') : 'overview';
    const visibleTabs = TABS.filter(([k]) => !['fuel', 'expenses', 'profit'].includes(k) || can('FINANCE_VIEW'));
    if (!visibleTabs.some(([k]) => k === current)) current = 'overview';

    container.innerHTML = `
      <div class="detail-hero">
        <span class="entity-icon lg">${icon('truck')}</span>
        <div class="grow"><h2>${esc(v.registrationNumber)} ${badge(v.status)} ${v.archived ? badge('ARCHIVED', { text: 'Archived' }) : ''}</h2>
          <div class="muted">${esc([v.name, label(v.vehicleType), [v.make, v.model].filter(Boolean).join(' '), v.manufactureYear].filter(Boolean).join(' · '))}</div></div>
        <div class="actions">
          <a class="btn" href="#/vehicles">${icon('chevron-left')}All vehicles</a>
          ${v.gpsDevice ? `<a class="btn" href="#/live?vehicle=${v.id}">${icon('map-pin')}Live</a><a class="btn" href="#/history?vehicleId=${v.id}">${icon('history')}Route history</a>` : ''}
        </div>
      </div>
      <nav class="tabs detail-tabs" aria-label="Vehicle sections">
        ${visibleTabs.map(([k, l, i]) => `<button type="button" data-tab="${k}" class="${k === current ? 'is-active' : ''}" aria-current="${k === current ? 'page' : 'false'}">${icon(i)}${esc(l)}</button>`).join('')}
      </nav>
      <div data-panel></div>`;
    const panel = $('[data-panel]', container);
    let alive = true;

    const loaders = {
        async overview() {
            const d = v.details || {};
            const [docs, photos] = await Promise.all([
                api('/api/documents/expiring', { query: { days: 30 } }).catch(() => []),
                api('/api/documents', { query: { vehicleId: v.id, type: 'PHOTO', size: 8 } }).catch(() => ({ items: [] })),
            ]);
            const mine = docs.filter((x) => x.owner?.kind === 'VEHICLE' && x.owner.id === v.id);
            return `<div class="detail-grid">
              ${cardHtml({ title: 'Vehicle', iconName: 'truck', body: kv([
                ['Registration', esc(v.registrationNumber)], ['Name / fleet no.', esc(v.name)], ['Type', esc(label(v.vehicleType))],
                ['Make / model', esc([v.make, v.model].filter(Boolean).join(' '))], ['Year', esc(v.manufactureYear)], ['Fuel', esc(label(v.fuelType))],
                ['Capacity', v.capacityTonnes == null ? null : `${fmtNumber(v.capacityTonnes, 1)} t`], ['Odometer', fmtKm(v.odometerKm)],
                ['Driver', v.driver ? `<a class="link" href="#/driver?id=${v.driver.id}">${esc(v.driver.name)}</a>` : '<span class="muted">Unassigned</span>'],
              ]) })}
              ${cardHtml({ title: 'Ownership & registration', iconName: 'file-badge', body: kv([
                ['Ownership', d.ownershipType ? esc(label(d.ownershipType)) : null], ['Registered owner', esc(d.ownerName)],
                ['Chassis no.', esc(d.chassisNumber)], ['Engine no.', esc(d.engineNumber)], ['Registered on', esc(fmtDate(d.registrationDate))],
                ['Registration valid until', d.registrationExpiry ? esc(fmtDate(d.registrationExpiry)) : null],
                ['Purchased', d.purchaseDate ? esc(fmtDate(d.purchaseDate)) : null], ['Purchase price', d.purchasePrice == null ? null : fmtMoney(d.purchasePrice)],
              ]) })}
              ${cardHtml({ title: 'Insurance', iconName: 'shield-check', body: kv([
                ['Insurer', esc(d.insuranceProvider)], ['Policy no.', esc(d.insurancePolicyNumber)],
                ['Valid until', d.insuranceExpiry ? esc(fmtDate(d.insuranceExpiry)) : null],
              ]) })}
              ${cardHtml({ title: 'Needs attention', iconName: 'triangle-alert', body: mine.length
                ? `<ul class="plain-list">${mine.map((x) => `<li>${badge(x.expiryState)} ${esc(x.typeLabel)} — ${esc(fmtDate(x.expiryDate))}</li>`).join('')}</ul>`
                : '<p class="muted">No documents expired or expiring in the next 30 days.</p>' })}
              ${photos.items.length ? cardHtml({ title: 'Photos', iconName: 'image', body: `<div class="photo-strip">${photos.items.filter((p) => p.hasFile).map((p) =>
                `<a href="${esc(buildUrl(`/api/documents/${p.id}/file`, { inline: true }))}" target="_blank" rel="noopener"><img src="${esc(buildUrl(`/api/documents/${p.id}/file`, { inline: true }))}" alt="${esc(v.registrationNumber)} photo" loading="lazy"></a>`).join('')}</div>` }) : ''}
              ${v.notes ? cardHtml({ title: 'Notes', iconName: 'file-text', body: `<p>${esc(v.notes)}</p>` }) : ''}
            </div>`;
        },
        async trips() {
            const r = await api('/api/trips', { query: { vehicleId: v.id, size: 50, sort: 'plannedStart,desc' } });
            return cardHtml({ title: `Trips (${fmtNumber(r.total)})`, iconName: 'route', bodyClass: 'flush', body: miniTable([
                ['Trip', (t) => `<span class="tag">#${t.id}</span>`],
                ['Route', (t) => `${esc(t.source)} → ${esc(t.destination)}`],
                ['Start', (t) => esc(fmtDateTime(t.actualStart || t.plannedStart))],
                ['Driver', (t) => esc(t.driver?.name || '—')],
                ['Distance', (t) => fmtKm(t.distanceKm), 'num'],
                ...(can('FINANCE_VIEW') ? [['Net profit', (t) => (t.revenue == null ? '—' : fmtMoney(t.profit?.netProfit)), 'num']] : []),
                ['Status', (t) => badge(t.status)],
            ], r.items, 'No trips for this vehicle yet.') + (r.total > 50 ? more('#/trips', 'Open all trips') : '') });
        },
        async fuel() {
            const r = await api('/api/fuel', { query: { vehicleId: v.id, size: 50 } });
            return cardHtml({ title: `Fuel (${fmtNumber(r.total)})`, iconName: 'fuel', bodyClass: 'flush', body: miniTable([
                ['Date', (f) => esc(fmtDate(f.fuelDate))], ['Station', (f) => esc(f.station || '—')], ['Litres', (f) => fmtLitres(f.litres), 'num'],
                ['Price/L', (f) => (f.pricePerLitre == null ? '—' : fmtMoney(f.pricePerLitre)), 'num'], ['Cost', (f) => fmtMoney(f.totalCost), 'num'],
                ['Odometer', (f) => fmtKm(f.odometerKm), 'num'], ['Mileage', (f) => (f.mileageKmPerLitre == null ? '—' : `${fmtNumber(f.mileageKmPerLitre, 2)} km/L`), 'num'],
                ['Cost/km', (f) => (f.costPerKm == null ? '—' : fmtMoney(f.costPerKm)), 'num'],
            ], r.items, 'No fuel recorded for this vehicle.') });
        },
        async expenses() {
            const r = await api('/api/expenses', { query: { vehicleId: v.id, size: 50 } });
            return cardHtml({ title: `Expenses (${fmtNumber(r.total)})`, iconName: 'receipt', bodyClass: 'flush', body: miniTable([
                ['Date', (e) => esc(fmtDate(e.expenseDate))], ['Category', (e) => esc(label(e.category))], ['Description', (e) => esc(e.description || '—')],
                ['Paid by', (e) => esc(e.paymentMethod ? label(e.paymentMethod) : '—')], ['Amount', (e) => fmtMoney(e.amount), 'num'],
            ], r.items, 'No expenses recorded for this vehicle.') });
        },
        async maintenance() {
            const r = await api('/api/maintenance', { query: { vehicleId: v.id, size: 50 } });
            return cardHtml({ title: `Maintenance (${fmtNumber(r.total)})`, iconName: 'wrench', bodyClass: 'flush', body: miniTable([
                ['Service', (m) => esc(label(m.serviceType))], ['Status', (m) => (m.overdue ? badge('OVERDUE') : badge(m.status))],
                ['Date', (m) => esc(fmtDate(m.completedDate || m.scheduledDate))], ['Workshop', (m) => esc(m.vendor || '—')],
                ['Downtime', (m) => (m.workshop?.downtimeDays == null ? '—' : `${fmtNumber(m.workshop.downtimeDays, 1)} d`), 'num'],
                ['Cost', (m) => (m.cost == null ? '—' : fmtMoney(m.cost)), 'num'], ['Next due', (m) => esc(fmtDate(m.nextServiceDate))],
            ], r.items, 'No services recorded for this vehicle.') });
        },
        async documents() {
            const r = await api('/api/documents', { query: { vehicleId: v.id, size: 100 } });
            const add = can('FLEET_EDIT') ? `<button type="button" class="btn btn-primary btn-sm" data-add-doc>${icon('plus')}Add document</button>` : '';
            setTimeout(() => {
                $('[data-add-doc]', panel)?.addEventListener('click', () => addDocumentDialog({ owner: { kind: 'VEHICLE', id: v.id, label: v.registrationNumber }, onDone: () => show('documents') }));
                $$('[data-doc]', panel).forEach((row) => row.addEventListener('click', () => {
                    const d = r.items.find((x) => String(x.id) === row.dataset.doc);
                    if (d) documentDrawer(d, { canEdit: can('FLEET_EDIT'), reload: () => show('documents') });
                }));
            });
            return cardHtml({ title: `Documents (${fmtNumber(r.total)})`, iconName: 'folder-open', actions: add, bodyClass: 'flush', body: r.items.length
                ? `<div class="table-wrap"><table class="data compact"><thead><tr><th>Document</th><th>Number</th><th>Valid until</th><th>File</th></tr></thead><tbody>
                  ${r.items.map((d) => `<tr class="is-clickable" data-doc="${d.id}"><td>${esc(d.typeLabel)}</td><td>${esc(d.documentNumber || '—')}</td><td>${expiryHtml(d)}</td><td>${fileLink(d)}</td></tr>`).join('')}</tbody></table></div>`
                : emptyHtml('Add the RC, insurance, fitness, PUC, permit and road-tax documents to get expiry reminders.', { title: 'No documents yet', iconName: 'folder-open' }) });
        },
        async gps() {
            const d = v.gpsDevice;
            if (!d) {
                return cardHtml({ title: 'GPS', iconName: 'satellite', body: emptyHtml('No GPS device is linked to this vehicle.', { title: 'No GPS device', iconName: 'satellite',
                    action: can('GPS_MANAGE') ? `<a class="btn btn-primary btn-sm" href="#/gps-connect?vehicle=${v.id}">${icon('plug-zap')}Connect GPS device</a>` : '' }) });
            }
            const live = await liveByVehicle().catch(() => ({ map: new Map() }));
            const l = live.map.get(v.id);
            return cardHtml({ title: 'GPS', iconName: 'satellite', body: kv([
                ['Device', `<a class="link" href="#/gps-device?id=${d.id}">${esc(d.name)}</a> <span class="muted mono">${esc(d.uniqueId || '')}</span>`],
                ['Type', esc(label(d.deviceType))], ['Registration', badge(d.registrationStatus)],
                ['Live status', l ? `${badge(l.status)}${live.source === 'DEMO' ? demoBadge() : ''}` : '<span class="muted">No live data</span>'],
                ['Speed', l ? esc(speedText(l)) : null], ['Location', l && hasPosition(l) ? esc(locationText(l)) : null],
                ['Last update', l?.lastUpdate ? esc(fmtAgo(l.lastUpdate)) : null],
              ]) + `<div class="btn-row"><a class="btn" href="#/live?vehicle=${v.id}">${icon('map-pin')}Show on map</a><a class="btn" href="#/history?vehicleId=${v.id}">${icon('history')}Route history</a></div>` });
        },
        async profit() {
            const from = params.get('from') || monthStartIso();
            const to = params.get('to') || todayIso();
            const r = await api('/api/profitability', { query: { vehicleId: v.id, from, to } });
            const t = r.totals;
            return cardHtml({ title: 'Profitability', subtitle: `${fmtDate(r.from)} – ${fmtDate(r.to)}`, iconName: 'indian-rupee',
                actions: `<a class="btn btn-sm" href="#/profitability?vehicleId=${v.id}&from=${from}&to=${to}">Change period</a>`,
                body: kv([
                    ['Completed trips', fmtNumber(t.trips)], ['Distance', fmtKm(t.distanceKm)], ['Revenue', fmtMoney(t.revenue)],
                    ['Trip costs', fmtMoney(t.tripCosts)], ['Fuel', fmtMoney(t.fuel)], ['Expenses', fmtMoney(t.expenses)], ['Maintenance', fmtMoney(t.maintenance)],
                    ['Total cost', fmtMoney(t.totalCost)], ['Net profit', `<strong class="${Number(t.netProfit) < 0 ? 'text-error' : 'text-success'}">${fmtMoney(t.netProfit)}</strong>`],
                    ['Cost per km', t.costPerKm == null ? '—' : `${fmtMoney(t.costPerKm)}/km`], ['Margin', t.marginPercent == null ? '—' : fmtPercent(t.marginPercent, 1)],
                    ['Outstanding', fmtMoney(t.outstanding)],
                ]) });
        },
        async drivers() {
            const list = await api(`/api/vehicles/${v.id}/assignments`);
            return cardHtml({ title: 'Driver history', iconName: 'users', bodyClass: 'flush', body: miniTable([
                ['Driver', (a) => `<a class="link" href="#/driver?id=${a.driverId}">${esc(a.driverName)}</a>`],
                ['From', (a) => esc(fmtDateTime(a.assignedAt))], ['Until', (a) => (a.unassignedAt ? esc(fmtDateTime(a.unassignedAt)) : badge('ACTIVE', { text: 'Current' }))],
                ['By', (a) => esc(a.assignedBy || '—')],
            ], list, 'No driver has been assigned to this vehicle yet.') });
        },
    };

    async function show(tab) {
        current = tab;
        $$('[data-tab]', container).forEach((b) => {
            b.classList.toggle('is-active', b.dataset.tab === tab);
            b.setAttribute('aria-current', b.dataset.tab === tab ? 'page' : 'false');
        });
        history.replaceState(null, '', `#/vehicle?id=${v.id}&tab=${tab}`);
        panel.innerHTML = loadingHtml();
        try {
            const html = await loaders[tab]();
            if (alive && current === tab) panel.innerHTML = html;
        } catch (err) {
            if (alive && current === tab) panel.innerHTML = errorHtml(err.message);
        }
    }
    $$('[data-tab]', container).forEach((b) => b.addEventListener('click', () => show(b.dataset.tab)));
    show(current);
    return () => { alive = false; };
}
