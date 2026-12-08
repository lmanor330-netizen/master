import { api } from '../api.js';
import { crudPage } from '../crud.js';
import { badge, detailsDialog, esc, fmtKm, fmtNumber, label, options, state } from '../ui.js';

export const title = ['Vehicles', 'Register vehicles, link GPS devices and assign drivers'];

const TYPES = ['TRUCK', 'TRAILER', 'TANKER', 'VAN', 'PICKUP', 'CAR', 'BUS', 'OTHER'];
const FUELS = ['DIESEL', 'PETROL', 'CNG', 'LPG', 'ELECTRIC', 'OTHER'];
const STATUSES = ['ACTIVE', 'IN_MAINTENANCE', 'INACTIVE'];

export function render(container) {
    let live = new Map();
    // Live GPS status per vehicle (best effort; the list works without it).
    api('/api/live').then((snapshot) => {
        live = new Map(snapshot.vehicles.filter((v) => v.vehicleId).map((v) => [v.vehicleId, { ...v, source: snapshot.source }]));
        page.reload();
    }).catch(() => {});

    const gpsCell = (v) => {
        if (!v.traccarDeviceId) return '<span class="muted">Not linked</span>';
        const l = live.get(v.id);
        const status = l ? `${badge(l.status)}${l.source === 'DEMO' ? '<span class="demo-tag">DEMO</span>' : ''}` : '';
        return `#${esc(v.traccarDeviceId)} ${status}`;
    };

    const page = crudPage(container, {
        endpoint: '/api/vehicles',
        singular: 'vehicle',
        plural: 'vehicles',
        searchPlaceholder: 'Registration, name, make, model…',
        filters: [
            { name: 'status', label: 'Status', options: options(STATUSES) },
            { name: 'type', label: 'Type', options: options(TYPES) },
            { name: 'hasGps', label: 'GPS', options: [{ value: 'true', label: 'Linked' }, { value: 'false', label: 'Not linked' }] },
        ],
        columns: [
            { label: 'Vehicle Number', render: (v) => `<strong>${esc(v.registrationNumber)}</strong>${v.name ? `<br><small class="muted">${esc(v.name)}</small>` : ''}` },
            { label: 'Type', render: (v) => `${esc(label(v.vehicleType))}${v.make || v.model ? `<br><small class="muted">${esc([v.make, v.model].filter(Boolean).join(' '))}</small>` : ''}` },
            { label: 'Driver', render: (v) => esc(v.driver?.name || '—') },
            { label: 'GPS device', render: gpsCell },
            { label: 'Odometer', render: (v) => fmtKm(v.odometerKm), className: 'num' },
            { label: 'Status', render: (v) => badge(v.status) },
        ],
        fields: vehicleFields,
        toForm: (v) => ({ ...v, driverId: v.driver?.id ?? null }),
        defaults: () => ({ vehicleType: 'TRUCK', fuelType: 'DIESEL', status: 'ACTIVE' }),
        view: (v) => detailsDialog(v.registrationNumber, [
            ['Registration', esc(v.registrationNumber)],
            ['Name', esc(v.name)],
            ['Type', esc(label(v.vehicleType))],
            ['Make / model', esc([v.make, v.model].filter(Boolean).join(' '))],
            ['Year', esc(v.manufactureYear)],
            ['Fuel', esc(label(v.fuelType))],
            ['Capacity', v.capacityTonnes === null ? null : `${fmtNumber(v.capacityTonnes, 1)} t`],
            ['Odometer', fmtKm(v.odometerKm)],
            ['Driver', esc(v.driver ? `${v.driver.name}${v.driver.phone ? ` (${v.driver.phone})` : ''}` : '')],
            ['GPS device', gpsCell(v)],
            ['Status', badge(v.status)],
            ['Notes', esc(v.notes)],
        ]),
    });
    return () => page.destroy();
}

async function vehicleFields(vehicle) {
    const [drivers, vehicles] = await Promise.all([api('/api/drivers/options'), api('/api/vehicles/options')]);
    const assigned = new Map(vehicles.filter((v) => v.driverId && v.id !== vehicle?.id).map((v) => [v.driverId, v.registrationNumber]));
    const driverOptions = drivers.map((d) => ({
        value: d.id,
        label: `${d.name}${assigned.has(d.id) ? ` — assigned to ${assigned.get(d.id)}` : ''}${d.status !== 'ACTIVE' ? ` (${label(d.status).toLowerCase()})` : ''}`,
    }));

    // Offer Traccar devices when Traccar is reachable; otherwise allow typing the device ID.
    let deviceField = {
        name: 'traccarDeviceId', label: 'GPS device ID (Traccar)', type: 'number', min: 1, step: 1,
        hint: state.config.traccarConfigured ? 'Traccar could not be reached; enter the device ID manually.'
            : 'Traccar is not configured yet; you can enter the device ID now or later.',
    };
    if (state.config.traccarConfigured) {
        try {
            const devices = await api('/api/gps/devices');
            const linked = new Map(vehicles.filter((v) => v.traccarDeviceId && v.id !== vehicle?.id).map((v) => [v.traccarDeviceId, v.registrationNumber]));
            deviceField = {
                name: 'traccarDeviceId', label: 'GPS device (Traccar)', type: 'select', numeric: true, blankLabel: '— No GPS device —',
                options: devices.map((d) => ({
                    value: d.id,
                    label: `${d.name} · ${d.uniqueId}${linked.has(d.id) ? ` — linked to ${linked.get(d.id)}` : ''}`,
                })),
                hint: 'Devices come from your Traccar server.',
            };
            if (vehicle?.traccarDeviceId && !devices.some((d) => d.id === vehicle.traccarDeviceId)) {
                deviceField.options.push({ value: vehicle.traccarDeviceId, label: `#${vehicle.traccarDeviceId} (not found in Traccar)` });
            }
        } catch {
            // keep the manual field
        }
    }
    return [
        { name: 'registrationNumber', label: 'Registration number', required: true, maxlength: 30, placeholder: 'TN 01 AB 1234' },
        { name: 'name', label: 'Name / fleet number', maxlength: 100 },
        { name: 'vehicleType', label: 'Type', type: 'select', required: true, options: options(TYPES) },
        { name: 'fuelType', label: 'Fuel', type: 'select', required: true, options: options(FUELS) },
        { name: 'make', label: 'Make', maxlength: 60, placeholder: 'Tata' },
        { name: 'model', label: 'Model', maxlength: 60, placeholder: 'Ultra 1918' },
        { name: 'manufactureYear', label: 'Year', type: 'number', min: 1950, max: 2100, step: 1 },
        { name: 'capacityTonnes', label: 'Capacity (tonnes)', type: 'number', min: 0, step: '0.01' },
        { name: 'odometerKm', label: 'Odometer (km)', type: 'number', min: 0, step: '0.1', hint: 'Updated automatically from trips, fuel and services.' },
        deviceField,
        { name: 'driverId', label: 'Assigned driver', type: 'select', numeric: true, options: driverOptions, blankLabel: '— No driver —' },
        { name: 'status', label: 'Status', type: 'select', required: true, options: options(STATUSES) },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
}
