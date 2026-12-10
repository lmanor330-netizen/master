import { api } from '../api.js';
import { crudPage } from '../crud.js';
import { refreshAlerts } from '../shell.js';
import {
    $, $$, avatarHtml, badge, detailsDrawer, entityHtml, esc, fmtDate, fmtNumber, icon, kpiHtml, options, setKpi, vehicleLabel,
} from '../ui.js';
import { kpiRow, loadSummary, pageHead } from './common.js';

const STATUSES = ['ACTIVE', 'ON_LEAVE', 'INACTIVE'];

function daysUntil(isoDate) {
    if (!isoDate) return null;
    const [y, m, d] = isoDate.split('-').map(Number);
    const today = new Date();
    return Math.round((Date.UTC(y, m - 1, d) - Date.UTC(today.getFullYear(), today.getMonth(), today.getDate())) / 86400000);
}

function licenceState(d) {
    if (!d.licenceExpiry) return '<span class="muted">No expiry date</span>';
    const days = daysUntil(d.licenceExpiry);
    if (d.licenceExpired) return badge('EXPIRED', { text: `Expired ${Math.abs(days)}d ago` });
    if (d.licenceExpiringSoon) return badge('DUE_SOON', { text: `Expires in ${days}d` });
    return `<span class="muted">Valid · ${esc(fmtDate(d.licenceExpiry))}</span>`;
}

export function render(container, { meta }) {
    const summaryKpis = kpiRow([
        kpiHtml({ label: 'Total drivers', key: 'total', iconName: 'users', tone: 'info', loading: true, button: true }),
        kpiHtml({ label: 'Active', key: 'active', iconName: 'circle-check', tone: 'success', loading: true, button: true }),
        kpiHtml({ label: 'On leave', key: 'leave', iconName: 'calendar', tone: 'neutral', loading: true, button: true }),
        kpiHtml({ label: 'Assigned to vehicles', key: 'assigned', iconName: 'truck', tone: 'violet', loading: true }),
        kpiHtml({ label: 'Licence alerts', key: 'licence', iconName: 'id-card', tone: 'warning', loading: true }),
    ], 'data-summary');

    const page = crudPage(container, {
        before: pageHead(meta) + summaryKpis,
        endpoint: '/api/drivers',
        singular: 'driver',
        plural: 'drivers',
        emptyIcon: 'users',
        searchPlaceholder: 'Search name, phone, email, licence…',
        defaultSort: 'name,asc',
        filters: [{ name: 'status', label: 'Status', options: options(STATUSES) }],
        columns: [
            { label: 'Driver', sort: 'name', render: (d) => entityHtml({ title: esc(d.name), sub: esc(d.email || ''), avatar: d.name }) },
            { label: 'Contact', render: (d) => (d.phone ? `<a href="tel:${esc(d.phone.replace(/\s+/g, ''))}">${esc(d.phone)}</a>` : '<span class="muted">—</span>') },
            { label: 'Licence', sort: 'licenceNumber', render: (d) => `${esc(d.licenceNumber)}${d.licenceClass ? ` <span class="tag">${esc(d.licenceClass)}</span>` : ''}` },
            { label: 'Licence expiry', sort: 'licenceExpiry', render: licenceState },
            { label: 'Assigned vehicle', render: (d) => (d.vehicle ? entityHtml({ title: esc(d.vehicle.registrationNumber), sub: esc(d.vehicle.name || ''), iconName: 'truck' }) : '<span class="muted">Unassigned</span>') },
            { label: 'Status', sort: 'status', render: (d) => badge(d.status) },
        ],
        fields: driverFields,
        rowLink: (d) => `#/driver?id=${d.id}`,
        toForm: (d) => ({ ...d, vehicleId: d.vehicle?.id ?? null }),
        defaults: () => ({ status: 'ACTIVE' }),
        onChange: () => { loadKpis(); refreshAlerts(); },
        view: (d, { edit, remove, canEdit }) => detailsDrawer({
            title: 'Driver details',
            hero: { lead: avatarHtml(d.name, 'lg'), title: esc(d.name), sub: esc(d.vehicle ? `Drives ${vehicleLabel(d.vehicle)}` : 'No vehicle assigned'), badges: badge(d.status) },
            sections: [
                { title: 'Contact', rows: [
                    ['Phone', d.phone ? `<a href="tel:${esc(d.phone.replace(/\s+/g, ''))}">${icon('phone', { size: 14 })} ${esc(d.phone)}</a>` : null],
                    ['Email', d.email ? `<a href="mailto:${esc(d.email)}">${icon('mail', { size: 14 })} ${esc(d.email)}</a>` : null],
                    ['Address', esc(d.address)],
                ] },
                { title: 'Licence', rows: [
                    ['Number', esc(d.licenceNumber)],
                    ['Class', esc(d.licenceClass)],
                    ['Expiry', d.licenceExpiry ? `${esc(fmtDate(d.licenceExpiry))} ${licenceState(d)}` : null],
                ] },
                { title: 'Assignment', rows: [['Vehicle', esc(d.vehicle ? vehicleLabel(d.vehicle) : '')]] },
                { title: 'Notes', rows: [['Notes', esc(d.notes)]] },
            ],
            actions: canEdit ? [
                { label: 'Edit', iconName: 'pencil', tone: 'primary', onClick: edit },
                { label: 'Delete', iconName: 'trash-2', tone: 'danger', onClick: remove },
            ] : [],
        }),
    });

    const kpiRoot = $('[data-summary]', container);
    async function loadKpis() {
        try {
            const { drivers: s } = await loadSummary();
            setKpi(kpiRoot, 'total', fmtNumber(s.total), `${fmtNumber(s.inactive)} inactive`);
            setKpi(kpiRoot, 'active', fmtNumber(s.active), s.total ? `${Math.round((s.active / s.total) * 100)}% of drivers` : 'No drivers yet');
            setKpi(kpiRoot, 'leave', fmtNumber(s.onLeave), 'Currently unavailable');
            setKpi(kpiRoot, 'assigned', fmtNumber(s.assigned), `${fmtNumber(Math.max(0, s.total - s.assigned))} without a vehicle`);
            setKpi(kpiRoot, 'licence', fmtNumber(s.licenceExpired + s.licenceExpiringSoon),
                `${fmtNumber(s.licenceExpired)} expired · ${fmtNumber(s.licenceExpiringSoon)} expiring in 30 days`);
        } catch {
            $$('[data-kpi] [data-value]', kpiRoot).forEach((el) => { el.textContent = '—'; });
        }
    }
    const quick = { total: { status: '' }, active: { status: 'ACTIVE' }, leave: { status: 'ON_LEAVE' } };
    kpiRoot.addEventListener('click', (e) => {
        const k = e.target.closest('[data-kpi]')?.dataset.kpi;
        if (quick[k]) page.setFilters(quick[k]);
    });
    loadKpis();
    return () => page.destroy();
}

async function driverFields(driver) {
    const vehicles = await api('/api/vehicles/options');
    const vehicleOptions = vehicles
        .filter((v) => !v.driverId || v.id === driver?.vehicle?.id)
        .map((v) => ({ value: v.id, label: v.name ? `${v.registrationNumber} (${v.name})` : v.registrationNumber }));
    return [
        { type: 'section', label: 'Personal details' },
        { name: 'name', label: 'Full name', required: true, maxlength: 150 },
        { name: 'status', label: 'Status', type: 'select', required: true, options: options(STATUSES) },
        { name: 'phone', label: 'Phone', type: 'tel', maxlength: 30, placeholder: '+91 98765 43210' },
        { name: 'email', label: 'Email', type: 'email', maxlength: 150 },
        { name: 'address', label: 'Address', full: true, maxlength: 300 },
        { type: 'section', label: 'Licence' },
        { name: 'licenceNumber', label: 'Licence number', required: true, maxlength: 50 },
        { name: 'licenceClass', label: 'Licence class', maxlength: 50, placeholder: 'HGMV / TRANS' },
        { name: 'licenceExpiry', label: 'Licence expiry', type: 'date' },
        { type: 'section', label: 'Assignment' },
        { name: 'vehicleId', label: 'Assign to vehicle', type: 'select', numeric: true, options: vehicleOptions, blankLabel: '— Not assigned —',
            hint: 'Only vehicles without a driver are listed.' },
        { type: 'section', label: 'Emergency contact & employment' },
        { name: 'emergencyContactName', label: 'Emergency contact', maxlength: 150 },
        { name: 'emergencyContactPhone', label: 'Emergency phone', type: 'tel', maxlength: 30, placeholder: '+91 90000 00000' },
        { name: 'dateOfBirth', label: 'Date of birth', type: 'date' },
        { name: 'joinedOn', label: 'Joined on', type: 'date' },
        { name: 'monthlySalary', label: 'Monthly salary (₹)', type: 'number', min: 0, step: '0.01' },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
}
