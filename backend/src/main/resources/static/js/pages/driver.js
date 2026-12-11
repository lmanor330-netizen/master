// One driver: profile and licence, trips and performance, advances and expenses, documents, vehicle history.
import { api } from '../api.js';
import { can } from '../crud.js';
import {
    $, $$, avatarHtml, badge, cardHtml, emptyHtml, errorHtml, esc, fmtDate, fmtDateTime, fmtKm, fmtMoney, fmtNumber, icon, label,
    loadingHtml,
} from '../ui.js';
import { addDocumentDialog, documentDrawer, expiryHtml, fileLink } from './documents.js';
import { miniTable } from './vehicle.js';

const TABS = [
    ['overview', 'Overview', 'user'],
    ['trips', 'Trips & performance', 'route'],
    ['money', 'Advances & expenses', 'wallet'],
    ['documents', 'Documents', 'folder-open'],
    ['vehicles', 'Vehicle history', 'truck'],
];

const kv = (rows) => `<dl class="kv">${rows.filter(([, v]) => v !== null && v !== undefined && v !== '').map(([k, v]) => `<dt>${esc(k)}</dt><dd>${v}</dd>`).join('')}</dl>`;

function licenceHtml(d) {
    if (!d.licenceExpiry) return '<span class="muted">Not recorded</span>';
    const days = d.licenceDaysRemaining;
    const state = d.licenceExpired ? 'EXPIRED' : d.licenceExpiringSoon ? 'DUE_SOON' : 'VALID';
    const text = days < 0 ? `Expired ${fmtNumber(-days)} days ago` : `${fmtNumber(days)} days left`;
    return `${esc(fmtDate(d.licenceExpiry))} ${badge(state, { text })}`;
}

export async function render(container, { params }) {
    const id = Number(params.get('id'));
    let d;
    try {
        d = await api(`/api/drivers/${id}`);
    } catch (err) {
        container.innerHTML = errorHtml(err.message);
        return undefined;
    }
    const tabs = TABS.filter(([k]) => k !== 'money' || can('FINANCE_VIEW'));
    let current = tabs.some(([k]) => k === params.get('tab')) ? params.get('tab') : 'overview';

    container.innerHTML = `
      <div class="detail-hero">
        ${avatarHtml(d.name, 'lg')}
        <div class="grow"><h2>${esc(d.name)} ${badge(d.status)}</h2>
          <div class="muted">${esc([d.phone, d.vehicle ? `Drives ${d.vehicle.registrationNumber}` : 'No vehicle assigned'].filter(Boolean).join(' · '))}</div></div>
        <div class="actions"><a class="btn" href="#/drivers">${icon('chevron-left')}All drivers</a>
          ${d.phone ? `<a class="btn" href="tel:${esc(d.phone.replace(/[^0-9+]/g, ''))}">${icon('phone')}Call</a>` : ''}</div>
      </div>
      <nav class="tabs detail-tabs" aria-label="Driver sections">
        ${tabs.map(([k, l, i]) => `<button type="button" data-tab="${k}" class="${k === current ? 'is-active' : ''}" aria-current="${k === current ? 'page' : 'false'}">${icon(i)}${esc(l)}</button>`).join('')}
      </nav>
      <div data-panel></div>`;
    const panel = $('[data-panel]', container);
    let alive = true;

    const loaders = {
        async overview() {
            return `<div class="detail-grid">
              ${cardHtml({ title: 'Contact', iconName: 'phone', body: kv([
                ['Phone', esc(d.phone)], ['Email', esc(d.email)], ['Address', esc(d.address)],
                ['Emergency contact', esc([d.emergencyContactName, d.emergencyContactPhone].filter(Boolean).join(' · '))],
              ]) })}
              ${cardHtml({ title: 'Licence', iconName: 'id-card', body: kv([
                ['Licence no.', esc(d.licenceNumber)], ['Class', esc(d.licenceClass)], ['Valid until', licenceHtml(d)],
              ]) })}
              ${cardHtml({ title: 'Employment', iconName: 'building-2', body: kv([
                ['Joined', esc(fmtDate(d.joinedOn))], ['Date of birth', esc(fmtDate(d.dateOfBirth))],
                ...(can('FINANCE_VIEW') ? [['Monthly salary', d.monthlySalary == null ? null : fmtMoney(d.monthlySalary)]] : []),
                ['Vehicle', d.vehicle ? `<a class="link" href="#/vehicle?id=${d.vehicle.id}">${esc(d.vehicle.registrationNumber)}</a>` : '<span class="muted">Unassigned</span>'],
              ]) })}
              ${d.notes ? cardHtml({ title: 'Notes', iconName: 'file-text', body: `<p>${esc(d.notes)}</p>` }) : ''}
            </div>`;
        },
        async trips() {
            const [all, done] = await Promise.all([
                api('/api/trips', { query: { driverId: d.id, size: 50, sort: 'plannedStart,desc' } }),
                api('/api/trips', { query: { driverId: d.id, status: 'COMPLETED', size: 200 } }),
            ]);
            const km = done.items.reduce((s, t) => s + Number(t.distanceKm || 0), 0);
            const revenue = done.items.reduce((s, t) => s + Number(t.revenue || 0), 0);
            const onTime = done.items.filter((t) => t.actualStart && t.plannedStart).length;
            const late = done.items.filter((t) => t.actualStart && t.plannedStart && new Date(t.actualStart) - new Date(t.plannedStart) > 3600000).length;
            const perf = cardHtml({ title: 'Performance', subtitle: done.total > 200 ? 'Latest 200 completed trips' : 'All completed trips', iconName: 'activity', body: kv([
                ['Completed trips', fmtNumber(done.total)], ['Distance', fmtKm(km)],
                ...(can('FINANCE_VIEW') ? [['Revenue', fmtMoney(revenue)]] : []),
                ['Started more than 1 h late', onTime ? `${fmtNumber(late)} of ${fmtNumber(onTime)} planned trips` : '—'],
              ]) + '<p class="muted small">Driving behaviour (harsh braking, speeding) needs GPS alerts; see Alerts.</p>' });
            return perf + cardHtml({ title: `Trips (${fmtNumber(all.total)})`, iconName: 'route', bodyClass: 'flush', body: miniTable([
                ['Trip', (t) => `<span class="tag">#${t.id}</span>`], ['Route', (t) => `${esc(t.source)} → ${esc(t.destination)}`],
                ['Vehicle', (t) => esc(t.vehicle.registrationNumber)], ['Start', (t) => esc(fmtDateTime(t.actualStart || t.plannedStart))],
                ['Distance', (t) => fmtKm(t.distanceKm), 'num'], ['Status', (t) => badge(t.status)],
            ], all.items, 'No trips for this driver yet.') });
        },
        async money() {
            const r = await api('/api/expenses', { query: { driverId: d.id, size: 100 } });
            const advances = r.items.filter((e) => e.category === 'DRIVER_ADVANCE').reduce((s, e) => s + Number(e.amount), 0);
            const other = r.items.filter((e) => e.category !== 'DRIVER_ADVANCE').reduce((s, e) => s + Number(e.amount), 0);
            return cardHtml({ title: 'Advances & expenses', iconName: 'wallet', subtitle: r.total > 100 ? 'Latest 100' : '', body: kv([
                ['Advances paid', fmtMoney(advances)], ['Other expenses (allowance, food…)', fmtMoney(other)],
              ]) + miniTable([
                ['Date', (e) => esc(fmtDate(e.expenseDate))], ['Category', (e) => esc(label(e.category))], ['Vehicle', (e) => esc(e.vehicle.registrationNumber)],
                ['Trip', (e) => (e.tripId ? `<span class="tag">#${e.tripId}</span>` : '—')], ['Description', (e) => esc(e.description || '—')],
                ['Amount', (e) => fmtMoney(e.amount), 'num'],
              ], r.items, 'Record advances and allowances under Expenses with this driver selected.') });
        },
        async documents() {
            const r = await api('/api/documents', { query: { driverId: d.id, size: 100 } });
            const add = can('FLEET_EDIT') ? `<button type="button" class="btn btn-primary btn-sm" data-add-doc>${icon('plus')}Add document</button>` : '';
            setTimeout(() => {
                $('[data-add-doc]', panel)?.addEventListener('click', () => addDocumentDialog({ owner: { kind: 'DRIVER', id: d.id, label: d.name }, onDone: () => show('documents') }));
                $$('[data-doc]', panel).forEach((row) => row.addEventListener('click', () => {
                    const doc = r.items.find((x) => String(x.id) === row.dataset.doc);
                    if (doc) documentDrawer(doc, { canEdit: can('FLEET_EDIT'), reload: () => show('documents') });
                }));
            });
            return cardHtml({ title: `Documents (${fmtNumber(r.total)})`, iconName: 'folder-open', actions: add, bodyClass: 'flush', body: r.items.length
                ? `<div class="table-wrap"><table class="data compact"><thead><tr><th>Document</th><th>Number</th><th>Valid until</th><th>File</th></tr></thead><tbody>
                  ${r.items.map((x) => `<tr class="is-clickable" data-doc="${x.id}"><td>${esc(x.typeLabel)}</td><td>${esc(x.documentNumber || '—')}</td><td>${expiryHtml(x)}</td><td>${fileLink(x)}</td></tr>`).join('')}</tbody></table></div>`
                : emptyHtml('Upload the driving licence and other documents to keep them with the driver record.', { title: 'No documents yet', iconName: 'folder-open' }) });
        },
        async vehicles() {
            const list = await api(`/api/drivers/${d.id}/assignments`);
            return cardHtml({ title: 'Vehicle history', iconName: 'truck', bodyClass: 'flush', body: miniTable([
                ['Vehicle', (a) => `<a class="link" href="#/vehicle?id=${a.vehicleId}">${esc(a.registrationNumber)}</a>`],
                ['From', (a) => esc(fmtDateTime(a.assignedAt))], ['Until', (a) => (a.unassignedAt ? esc(fmtDateTime(a.unassignedAt)) : badge('ACTIVE', { text: 'Current' }))],
                ['By', (a) => esc(a.assignedBy || '—')],
            ], list, 'This driver has not been assigned to a vehicle yet.') });
        },
    };

    async function show(tab) {
        current = tab;
        $$('[data-tab]', container).forEach((b) => {
            b.classList.toggle('is-active', b.dataset.tab === tab);
            b.setAttribute('aria-current', b.dataset.tab === tab ? 'page' : 'false');
        });
        history.replaceState(null, '', `#/driver?id=${d.id}&tab=${tab}`);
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
