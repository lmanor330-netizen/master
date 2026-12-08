import { api } from '../api.js';
import { crudPage, lookups } from '../crud.js';
import {
    $, badge, detailsDialog, emptyHtml, errorHtml, esc, fmtDate, fmtKm, fmtMoney, formDialog, label, loadingHtml, options,
    rowState, state, todayIso, toast, vehicleLabel,
} from '../ui.js';

export const title = ['Maintenance', 'Service history, upcoming services and maintenance costs'];

const TYPES = ['GENERAL_SERVICE', 'OIL_CHANGE', 'TYRES', 'BRAKES', 'BATTERY', 'ENGINE', 'ELECTRICAL', 'BODY', 'INSPECTION', 'OTHER'];
const STATUSES = ['SCHEDULED', 'COMPLETED', 'CANCELLED'];

export async function render(container) {
    let refs;
    try {
        refs = await lookups();
    } catch (err) {
        refs = { vehicleOptions: [] };
        toast(`Vehicle list unavailable: ${err.message}`, 'error');
    }

    const fields = () => [
        { name: 'vehicleId', label: 'Vehicle', type: 'select', required: true, numeric: true, options: refs.vehicleOptions },
        { name: 'serviceType', label: 'Service type', type: 'select', required: true, options: options(TYPES) },
        { name: 'status', label: 'Status', type: 'select', required: true, options: options(STATUSES) },
        { name: 'scheduledDate', label: 'Scheduled date', type: 'date', hint: 'Required for scheduled services.' },
        { name: 'completedDate', label: 'Completed date', type: 'date', hint: 'Defaults to today when completed.' },
        { name: 'odometerKm', label: 'Odometer at service (km)', type: 'number', min: 0, step: '0.1' },
        { name: 'cost', label: 'Cost', type: 'number', min: 0, step: '0.01' },
        { name: 'vendor', label: 'Workshop / vendor', maxlength: 150 },
        { name: 'nextServiceDate', label: 'Next service date', type: 'date' },
        { name: 'nextServiceOdometer', label: 'Next service at (km)', type: 'number', min: 0, step: '0.1' },
        { name: 'description', label: 'Work description', full: true, maxlength: 500 },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];

    const upcomingPanel = `<div class="panel">
        <h2>Upcoming &amp; overdue services <small class="muted">(next 30 days or within 1,000 km)</small></h2>
        <table><thead><tr><th>Vehicle</th><th>Service</th><th>Due date</th><th>Due at</th><th>Current odometer</th><th>Status</th><th></th></tr></thead>
        <tbody data-upcoming>${rowState(7, loadingHtml())}</tbody></table></div>`;

    const page = crudPage(container, {
        before: upcomingPanel,
        endpoint: '/api/maintenance',
        singular: 'service record',
        plural: 'service records',
        searchPlaceholder: 'Description, vendor, vehicle…',
        filters: [
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'status', label: 'Status', options: options(STATUSES) },
            { name: 'serviceType', label: 'Service', options: options(TYPES) },
        ],
        columns: [
            { label: 'Vehicle', render: (m) => `<strong>${esc(m.vehicle.registrationNumber)}</strong>` },
            { label: 'Service', render: (m) => `${esc(label(m.serviceType))}${m.description ? `<br><small class="muted">${esc(m.description)}</small>` : ''}` },
            { label: 'Date', render: (m) => esc(fmtDate(m.completedDate || m.scheduledDate)) },
            { label: 'Odometer', render: (m) => (m.odometerKm === null ? '—' : fmtKm(m.odometerKm)), className: 'num' },
            { label: 'Cost', render: (m) => fmtMoney(m.cost), className: 'num' },
            { label: 'Status', render: (m) => `${badge(m.status)}${m.overdue ? ` ${badge('OVERDUE')}` : ''}` },
        ],
        rowActions: (m) => (m.status === 'SCHEDULED' ? [{ label: 'Complete', onClick: complete }] : []),
        fields: async () => fields(),
        toForm: (m) => ({ ...m, vehicleId: m.vehicle.id }),
        defaults: () => ({ status: 'SCHEDULED', scheduledDate: todayIso() }),
        onChange: loadUpcoming,
        view: (m) => detailsDialog(`${label(m.serviceType)} · ${m.vehicle.registrationNumber}`, [
            ['Vehicle', esc(vehicleLabel(m.vehicle))],
            ['Service type', esc(label(m.serviceType))],
            ['Status', `${badge(m.status)}${m.overdue ? ` ${badge('OVERDUE')}` : ''}`],
            ['Scheduled date', esc(fmtDate(m.scheduledDate))],
            ['Completed date', esc(fmtDate(m.completedDate))],
            ['Odometer', m.odometerKm === null ? null : fmtKm(m.odometerKm)],
            ['Cost', m.cost === null ? null : fmtMoney(m.cost)],
            ['Vendor', esc(m.vendor)],
            ['Next service date', esc(fmtDate(m.nextServiceDate))],
            ['Next service at', m.nextServiceOdometer === null ? null : fmtKm(m.nextServiceOdometer)],
            ['Description', esc(m.description)],
            ['Notes', esc(m.notes)],
        ]),
    });

    function complete(m, reload) {
        formDialog({
            title: `Complete ${label(m.serviceType).toLowerCase()} · ${m.vehicle.registrationNumber}`,
            submitLabel: 'Mark completed',
            fields: fields().filter((f) => ['completedDate', 'odometerKm', 'cost', 'vendor', 'nextServiceDate', 'nextServiceOdometer', 'notes'].includes(f.name)),
            values: { ...m, completedDate: todayIso() },
            onSubmit: async (v) => {
                await api(`/api/maintenance/${m.id}`, { method: 'PUT', body: {
                    vehicleId: m.vehicle.id, serviceType: m.serviceType, description: m.description, scheduledDate: m.scheduledDate,
                    ...v, status: 'COMPLETED' } });
                toast('Service marked completed', 'ok');
                reload();
                loadUpcoming();
            },
        });
    }

    async function loadUpcoming() {
        const tbody = $('[data-upcoming]', container);
        if (!tbody) return;
        try {
            const list = await api('/api/maintenance/upcoming', { query: { days: 30 } });
            if (!list.length) {
                tbody.innerHTML = rowState(7, emptyHtml('No services due in the next 30 days.', '✅'));
                return;
            }
            tbody.innerHTML = list.map((u, i) => `<tr>
                <td><strong>${esc(u.vehicle.registrationNumber)}</strong></td>
                <td>${esc(label(u.serviceType))}<br><small class="muted">${u.source === 'SCHEDULED' ? 'Scheduled' : 'Next service from last record'}</small></td>
                <td>${esc(fmtDate(u.dueDate))}</td>
                <td>${u.dueOdometerKm === null ? '—' : fmtKm(u.dueOdometerKm)}</td>
                <td>${u.currentOdometerKm === null ? '—' : fmtKm(u.currentOdometerKm)}</td>
                <td>${u.overdue ? badge('OVERDUE') : '<span class="status due">Due soon</span>'}</td>
                <td>${state.user.canEdit && u.source === 'NEXT_SERVICE' ? `<button type="button" class="btn small" data-schedule="${i}">Schedule</button>` : ''}</td>
              </tr>`).join('');
            tbody.querySelectorAll('[data-schedule]').forEach((b) => b.addEventListener('click', () => {
                const u = list[Number(b.dataset.schedule)];
                formDialog({
                    title: `Schedule ${label(u.serviceType).toLowerCase()} · ${u.vehicle.registrationNumber}`,
                    fields: fields(),
                    values: { vehicleId: u.vehicle.id, serviceType: u.serviceType, status: 'SCHEDULED', scheduledDate: u.dueDate || todayIso() },
                    onSubmit: async (v) => {
                        await api('/api/maintenance', { method: 'POST', body: v });
                        toast('Service scheduled', 'ok');
                        page.reload();
                        loadUpcoming();
                    },
                });
            }));
        } catch (err) {
            tbody.innerHTML = rowState(7, errorHtml(err.message));
            $('[data-retry]', tbody)?.addEventListener('click', loadUpcoming);
        }
    }
    loadUpcoming();

    return () => page.destroy();
}
