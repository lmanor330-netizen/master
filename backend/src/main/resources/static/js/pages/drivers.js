import { api } from '../api.js';
import { crudPage } from '../crud.js';
import { badge, detailsDialog, esc, fmtDate, options, vehicleLabel } from '../ui.js';

export const title = ['Drivers', 'Driver records, licences, contact details and vehicle assignments'];

const STATUSES = ['ACTIVE', 'ON_LEAVE', 'INACTIVE'];

function licenceCell(d) {
    const flag = d.licenceExpired ? ` ${badge('EXPIRED')}` : d.licenceExpiringSoon ? ' <span class="status due">Expires soon</span>' : '';
    return `${esc(d.licenceNumber)}${d.licenceClass ? ` <small class="muted">(${esc(d.licenceClass)})</small>` : ''}<br>
        <small class="muted">Expires ${esc(fmtDate(d.licenceExpiry))}</small>${flag}`;
}

export function render(container) {
    const page = crudPage(container, {
        endpoint: '/api/drivers',
        singular: 'driver',
        plural: 'drivers',
        searchPlaceholder: 'Name, phone, email, licence…',
        filters: [{ name: 'status', label: 'Status', options: options(STATUSES) }],
        columns: [
            { label: 'Name', render: (d) => `<strong>${esc(d.name)}</strong>` },
            { label: 'Contact', render: (d) => `${esc(d.phone || '—')}${d.email ? `<br><small class="muted">${esc(d.email)}</small>` : ''}` },
            { label: 'Licence', render: licenceCell },
            { label: 'Assigned vehicle', render: (d) => esc(d.vehicle ? vehicleLabel(d.vehicle) : '—') },
            { label: 'Status', render: (d) => badge(d.status) },
        ],
        fields: driverFields,
        toForm: (d) => ({ ...d, vehicleId: d.vehicle?.id ?? null }),
        defaults: () => ({ status: 'ACTIVE' }),
        view: (d) => detailsDialog(d.name, [
            ['Name', esc(d.name)],
            ['Phone', esc(d.phone)],
            ['Email', esc(d.email)],
            ['Address', esc(d.address)],
            ['Licence number', esc(d.licenceNumber)],
            ['Licence class', esc(d.licenceClass)],
            ['Licence expiry', `${esc(fmtDate(d.licenceExpiry))}${d.licenceExpired ? ` ${badge('EXPIRED')}` : d.licenceExpiringSoon ? ' <span class="status due">Expires soon</span>' : ''}`],
            ['Assigned vehicle', esc(d.vehicle ? vehicleLabel(d.vehicle) : '')],
            ['Status', badge(d.status)],
            ['Notes', esc(d.notes)],
        ]),
    });
    return () => page.destroy();
}

async function driverFields(driver) {
    const vehicles = await api('/api/vehicles/options');
    const vehicleOptions = vehicles
        .filter((v) => !v.driverId || v.id === driver?.vehicle?.id)
        .map((v) => ({ value: v.id, label: v.name ? `${v.registrationNumber} (${v.name})` : v.registrationNumber }));
    return [
        { name: 'name', label: 'Full name', required: true, maxlength: 150 },
        { name: 'phone', label: 'Phone', type: 'tel', maxlength: 30, placeholder: '+91 98765 43210' },
        { name: 'email', label: 'Email', type: 'email', maxlength: 150 },
        { name: 'status', label: 'Status', type: 'select', required: true, options: options(STATUSES) },
        { name: 'licenceNumber', label: 'Licence number', required: true, maxlength: 50 },
        { name: 'licenceClass', label: 'Licence class', maxlength: 50, placeholder: 'HGMV / TRANS' },
        { name: 'licenceExpiry', label: 'Licence expiry', type: 'date' },
        { name: 'vehicleId', label: 'Assign to vehicle', type: 'select', numeric: true, options: vehicleOptions, blankLabel: '— Not assigned —',
            hint: 'Only vehicles without a driver are listed.' },
        { name: 'address', label: 'Address', full: true, maxlength: 300 },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
}
