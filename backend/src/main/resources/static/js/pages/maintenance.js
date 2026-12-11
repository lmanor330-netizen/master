import { api } from '../api.js';
import { crudPage, flatten, nest, emptyRefs, lookups } from '../crud.js';
import { refreshAlerts } from '../shell.js';
import {
    $, alertHtml, badge, cardHtml, change, deltaHtml, detailsDrawer, emptyHtml, entityHtml, errorHtml, esc, fmtDate, fmtKm, fmtMoney, fmtNumber,
    formDialog, icon, kpiHtml, label, options, rowState, setKpi, skeletonRows, state, todayIso, toast, vehicleLabel,
} from '../ui.js';
import { kpiRow, loadSummary, monthToDate, pageHead } from './common.js';

const TYPES = ['GENERAL_SERVICE', 'OIL_CHANGE', 'TYRES', 'BRAKES', 'BATTERY', 'ENGINE', 'ELECTRICAL', 'BODY', 'INSPECTION', 'OTHER'];
const STATUSES = ['SCHEDULED', 'COMPLETED', 'CANCELLED'];

function daysUntil(isoDate) {
    if (!isoDate) return null;
    const [y, m, d] = isoDate.split('-').map(Number);
    const t = new Date();
    return Math.round((Date.UTC(y, m - 1, d) - Date.UTC(t.getFullYear(), t.getMonth(), t.getDate())) / 86400000);
}

/** Priority: overdue = critical, due within 7 days = high, otherwise normal. */
function priority(u) {
    const days = daysUntil(u.dueDate);
    if (u.overdue) return ['critical', 'Critical'];
    if (days !== null && days <= 7) return ['high', 'High'];
    return ['normal', 'Normal'];
}

function dueText(u) {
    const days = daysUntil(u.dueDate);
    if (days === null) return u.dueOdometerKm === null ? '—' : `At ${fmtKm(u.dueOdometerKm)}`;
    if (days < 0) return `${Math.abs(days)} day${days === -1 ? '' : 's'} overdue`;
    if (days === 0) return 'Due today';
    return `In ${days} day${days === 1 ? '' : 's'}`;
}

export async function render(container, { meta }) {
    let refs;
    try {
        refs = await lookups();
    } catch (err) {
        refs = emptyRefs;
        toast(`Vehicle list unavailable: ${err.message}`, 'error');
    }

    const fields = () => [
        { type: 'section', label: 'Service' },
        { name: 'vehicleId', label: 'Vehicle', type: 'select', required: true, numeric: true, options: refs.vehicleOptions },
        { name: 'serviceType', label: 'Service type', type: 'select', required: true, options: options(TYPES) },
        { name: 'status', label: 'Status', type: 'select', required: true, options: options(STATUSES) },
        { name: 'scheduledDate', label: 'Scheduled date', type: 'date', hint: 'Required for scheduled services.' },
        { name: 'description', label: 'Work description', full: true, maxlength: 500 },
        { type: 'section', label: 'Completion & cost' },
        { name: 'completedDate', label: 'Completed date', type: 'date', hint: 'Defaults to today when completed.' },
        { name: 'odometerKm', label: 'Odometer at service (km)', type: 'number', min: 0, step: '0.1' },
        { name: 'cost', label: 'Cost', type: 'number', min: 0, step: '0.01' },
        { name: 'vendor', label: 'Workshop / vendor', maxlength: 150 },
        { name: 'workshop.invoiceNumber', label: 'Invoice number', maxlength: 60 },
        { name: 'workshop.partsCost', label: 'Parts cost (₹)', type: 'number', min: 0, step: '0.01' },
        { name: 'workshop.labourCost', label: 'Labour cost (₹)', type: 'number', min: 0, step: '0.01', hint: 'Cost is the sum of parts and labour if left empty.' },
        { name: 'workshop.downtimeDays', label: 'Downtime (days)', type: 'number', min: 0, step: '0.5' },
        { name: 'workshop.parts', label: 'Parts replaced', type: 'textarea', maxlength: 2000 },
        { type: 'section', label: 'Next service' },
        { name: 'workshop.intervalDays', label: 'Service every (days)', type: 'number', min: 0, step: 1, hint: 'Fills in the next service date when completed.' },
        { name: 'workshop.intervalKm', label: 'Service every (km)', type: 'number', min: 0, step: 1 },
        { name: 'nextServiceDate', label: 'Next service date', type: 'date' },
        { name: 'nextServiceOdometer', label: 'Next service at (km)', type: 'number', min: 0, step: '0.1' },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];

    const before = pageHead(meta) + kpiRow([
        kpiHtml({ label: 'Scheduled', key: 'scheduled', iconName: 'calendar-clock', tone: 'info', loading: true, button: true }),
        kpiHtml({ label: 'Due in 14 days', key: 'due', iconName: 'clock', tone: 'warning', loading: true }),
        kpiHtml({ label: 'Overdue', key: 'overdue', iconName: 'triangle-alert', tone: 'error', loading: true }),
        kpiHtml({ label: 'Cost this month', key: 'cost', iconName: 'wallet', tone: 'neutral', loading: true }),
    ], 'data-summary') + `<div data-overdue-alert></div>` + cardHtml({
        title: 'Upcoming & overdue services', iconName: 'calendar-clock', subtitle: 'Next 30 days, or within 1,000 km of the next-service reading',
        bodyClass: 'flush',
        body: `<div class="table-wrap"><table class="data"><thead><tr><th>Priority</th><th>Vehicle</th><th>Service</th><th>Due</th>
            <th class="num">Due at</th><th class="num">Current odometer</th><th class="num"><span class="sr-only">Actions</span></th></tr></thead>
            <tbody data-upcoming>${skeletonRows(7, 3)}</tbody></table></div>`,
    }) + '<h2 class="section-title">Service history</h2>';

    const page = crudPage(container, {
        before,
        endpoint: '/api/maintenance',
        singular: 'service record',
        plural: 'service records',
        emptyIcon: 'wrench',
        searchPlaceholder: 'Search description, vendor, vehicle…',
        defaultSort: 'scheduledDate,desc',
        filters: [
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'status', label: 'Status', options: options(STATUSES) },
            { name: 'serviceType', label: 'Service', options: options(TYPES) },
        ],
        columns: [
            { label: 'Vehicle', sort: 'vehicle', render: (m) => entityHtml({ title: esc(m.vehicle.registrationNumber), sub: esc(m.vendor || ''), iconName: 'wrench' }) },
            { label: 'Service', sort: 'serviceType', render: (m) => `${esc(label(m.serviceType))}${m.description ? `<div class="entity-sub truncate">${esc(m.description)}</div>` : ''}` },
            { label: 'Date', sort: 'scheduledDate', render: (m) => `${esc(fmtDate(m.completedDate || m.scheduledDate))}<div class="entity-sub">${m.completedDate ? 'Completed' : 'Scheduled'}</div>` },
            { label: 'Odometer', className: 'num', render: (m) => (m.odometerKm === null ? '—' : fmtKm(m.odometerKm)) },
            { label: 'Cost', sort: 'cost', className: 'num', render: (m) => fmtMoney(m.cost) },
            { label: 'Status', sort: 'status', render: (m) => `${badge(m.status)}${m.overdue ? ` ${badge('OVERDUE')}` : ''}` },
        ],
        rowActions: (m) => (m.status === 'SCHEDULED' ? [{ label: 'Complete', iconName: 'check', onClick: complete }] : []),
        fields: async () => fields(),
        toForm: (m) => ({ ...m, vehicleId: m.vehicle.id }),
        defaults: () => ({ status: 'SCHEDULED', scheduledDate: todayIso() }),
        onChange: () => { loadUpcoming(); loadKpis(); refreshAlerts(); },
        view: (m, { edit, remove, canEdit, reload }) => detailsDrawer({
            title: 'Service record',
            hero: { lead: `<span class="entity-icon lg">${icon('wrench')}</span>`, title: esc(label(m.serviceType)), sub: esc(vehicleLabel(m.vehicle)),
                badges: `${badge(m.status)}${m.overdue ? badge('OVERDUE') : ''}` },
            sections: [
                { title: 'Service', rows: [
                    ['Vehicle', esc(vehicleLabel(m.vehicle))],
                    ['Service type', esc(label(m.serviceType))],
                    ['Scheduled', esc(fmtDate(m.scheduledDate))],
                    ['Completed', esc(fmtDate(m.completedDate))],
                    ['Description', esc(m.description)],
                ] },
                { title: 'Cost & vendor', rows: [
                    ['Odometer', m.odometerKm === null ? null : fmtKm(m.odometerKm)],
                    ['Cost', m.cost === null ? null : fmtMoney(m.cost)],
                    ['Vendor', esc(m.vendor)],
                ] },
                { title: 'Next service', rows: [
                    ['Date', esc(fmtDate(m.nextServiceDate))],
                    ['At', m.nextServiceOdometer === null ? null : fmtKm(m.nextServiceOdometer)],
                ] },
                { title: 'Notes', rows: [['Notes', esc(m.notes)]] },
            ],
            actions: canEdit ? [
                ...(m.status === 'SCHEDULED' ? [{ label: 'Mark completed', iconName: 'check', tone: 'primary', onClick: () => complete(m, reload) }] : []),
                { label: 'Edit', iconName: 'pencil', onClick: edit },
                { label: 'Delete', iconName: 'trash-2', tone: 'danger', onClick: remove },
            ] : [],
        }),
    });

    function complete(m, reload) {
        formDialog({
            title: `Complete ${label(m.serviceType).toLowerCase()} · ${m.vehicle.registrationNumber}`,
            submitLabel: 'Mark completed',
            fields: fields().filter((f) => ['completedDate', 'odometerKm', 'cost', 'vendor', 'workshop.invoiceNumber', 'workshop.partsCost', 'workshop.labourCost', 'workshop.downtimeDays', 'nextServiceDate', 'nextServiceOdometer', 'notes'].includes(f.name)),
            values: flatten({ ...m, completedDate: todayIso() }),
            onSubmit: async (values) => {
                const v = nest(values);
                await api(`/api/maintenance/${m.id}`, { method: 'PUT', body: {
                    vehicleId: m.vehicle.id, serviceType: m.serviceType, description: m.description, scheduledDate: m.scheduledDate,
                    ...v, workshop: { ...m.workshop, ...v.workshop }, status: 'COMPLETED' } });
                toast('Service marked completed', 'success');
                reload();
                loadUpcoming();
                loadKpis();
                refreshAlerts();
            },
        });
    }

    function schedule(u) {
        formDialog({
            title: `Schedule ${label(u.serviceType).toLowerCase()} · ${u.vehicle.registrationNumber}`,
            submitLabel: 'Schedule service',
            fields: fields(),
            values: { vehicleId: u.vehicle.id, serviceType: u.serviceType, status: 'SCHEDULED', scheduledDate: u.dueDate || todayIso() },
            onSubmit: async (v) => {
                await api('/api/maintenance', { method: 'POST', body: v });
                toast('Service scheduled', 'success');
                page.reload();
                loadUpcoming();
                loadKpis();
                refreshAlerts();
            },
        });
    }

    async function loadUpcoming() {
        const tbody = $('[data-upcoming]', container);
        if (!tbody) return;
        try {
            const list = await api('/api/maintenance/upcoming', { query: { days: 30 } });
            if (!alive) return;
            const overdue = list.filter((u) => u.overdue).length;
            $('[data-overdue-alert]', container).innerHTML = overdue
                ? alertHtml('error', `<strong>${overdue} service${overdue === 1 ? ' is' : 's are'} overdue.</strong> Overdue vehicles should be serviced before their next trip.`)
                : '';
            if (!list.length) {
                tbody.innerHTML = rowState(7, emptyHtml('No services are due in the next 30 days.', { title: 'All caught up', iconName: 'circle-check' }));
                return;
            }
            tbody.innerHTML = list.map((u, i) => {
                const [cls, text] = priority(u);
                return `<tr>
                <td><span class="priority ${cls}">${text}</span></td>
                <td>${entityHtml({ title: esc(u.vehicle.registrationNumber), sub: esc(u.vehicle.name || ''), iconName: 'truck' })}</td>
                <td>${esc(label(u.serviceType))}<div class="entity-sub">${u.source === 'SCHEDULED' ? 'Scheduled' : 'Next service from last record'}</div></td>
                <td>${u.overdue ? badge('OVERDUE', { text: dueText(u) }) : badge('DUE_SOON', { text: dueText(u) })}<div class="entity-sub">${esc(fmtDate(u.dueDate))}</div></td>
                <td class="num">${u.dueOdometerKm === null ? '—' : fmtKm(u.dueOdometerKm)}</td>
                <td class="num">${u.currentOdometerKm === null ? '—' : fmtKm(u.currentOdometerKm)}</td>
                <td class="actions-cell">${state.user.canEdit && u.source === 'NEXT_SERVICE' ? `<button type="button" class="btn btn-sm" data-schedule="${i}">${icon('calendar-clock')}Schedule</button>` : ''}</td>
              </tr>`;
            }).join('');
            tbody.querySelectorAll('[data-schedule]').forEach((b) => b.addEventListener('click', () => schedule(list[Number(b.dataset.schedule)])));
        } catch (err) {
            if (!alive) return;
            tbody.innerHTML = rowState(7, errorHtml(err.message));
            $('[data-retry]', tbody)?.addEventListener('click', loadUpcoming);
        }
    }

    const kpiRoot = $('[data-summary]', container);
    let alive = true;
    async function loadKpis() {
        try {
            const [{ maintenance: s }, mtd] = await Promise.all([loadSummary(), monthToDate()]);
            setKpi(kpiRoot, 'scheduled', fmtNumber(s.scheduled), 'Open service jobs');
            setKpi(kpiRoot, 'due', fmtNumber(s.dueSoon), 'Plan these soon');
            setKpi(kpiRoot, 'overdue', fmtNumber(s.overdue), s.overdue ? 'Needs attention' : 'Nothing overdue');
            const c = mtd.cur.money.maintenanceCost;
            setKpi(kpiRoot, 'cost', fmtMoney(c, { compact: true }), deltaHtml(change(c, mtd.prev.money.maintenanceCost)) || 'Month to date');
        } catch {
            kpiRoot.querySelectorAll('[data-value]').forEach((el) => { el.textContent = '—'; });
        }
    }
    kpiRoot.addEventListener('click', (e) => {
        if (e.target.closest('[data-kpi="scheduled"]')) page.setFilters({ status: 'SCHEDULED' });
    });

    loadUpcoming();
    loadKpis();
    return () => {
        alive = false;
        page.destroy();
    };
}
