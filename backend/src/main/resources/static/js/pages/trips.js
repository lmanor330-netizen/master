import { api } from '../api.js';
import { crudPage, lookups } from '../crud.js';
import { badge, detailsDialog, esc, fmtDateTime, fmtKm, fmtMoney, formDialog, options, toast, vehicleLabel } from '../ui.js';

export const title = ['Trips', 'Plan, dispatch and complete trips'];

const STATUSES = ['PLANNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED'];

const toRequest = (t) => ({
    vehicleId: t.vehicle.id, driverId: t.driver?.id ?? null, source: t.source, destination: t.destination,
    plannedStart: t.plannedStart, actualStart: t.actualStart, actualEnd: t.actualEnd, startOdometerKm: t.startOdometerKm,
    endOdometerKm: t.endOdometerKm, distanceKm: t.distanceKm, cargo: t.cargo, revenue: t.revenue, status: t.status, notes: t.notes,
});

export async function render(container) {
    let refs;
    try {
        refs = await lookups();
    } catch (err) {
        refs = { vehicles: [], drivers: [], vehicleOptions: [], driverOptions: [] };
        toast(`Vehicle list unavailable: ${err.message}`, 'error');
    }

    const page = crudPage(container, {
        endpoint: '/api/trips',
        singular: 'trip',
        plural: 'trips',
        searchPlaceholder: 'Source, destination, cargo, vehicle…',
        filters: [
            { name: 'status', label: 'Status', options: options(STATUSES) },
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'from', label: 'From', type: 'date' },
            { name: 'to', label: 'To', type: 'date' },
        ],
        columns: [
            { label: 'Vehicle', render: (t) => `<strong>${esc(t.vehicle.registrationNumber)}</strong>` },
            { label: 'Driver', render: (t) => esc(t.driver?.name || '—') },
            { label: 'Route', render: (t) => `${esc(t.source)} → ${esc(t.destination)}${t.cargo ? `<br><small class="muted">${esc(t.cargo)}</small>` : ''}` },
            { label: 'Start', render: (t) => esc(fmtDateTime(t.actualStart || t.plannedStart)) },
            { label: 'Distance', render: (t) => fmtKm(t.distanceKm), className: 'num' },
            { label: 'Status', render: (t) => badge(t.status) },
        ],
        rowActions: (t) => [
            ...(t.status === 'PLANNED' ? [{ label: 'Start', onClick: startTrip }] : []),
            ...(t.status === 'IN_PROGRESS' ? [{ label: 'Complete', onClick: completeTrip }] : []),
        ],
        fields: async () => tripFields(refs),
        toForm: (t) => ({ ...t, vehicleId: t.vehicle.id, driverId: t.driver?.id ?? null }),
        defaults: () => ({ status: 'PLANNED' }),
        view: (t) => detailsDialog(`Trip #${t.id}`, [
            ['Vehicle', esc(vehicleLabel(t.vehicle))],
            ['Driver', esc(t.driver?.name)],
            ['Source', esc(t.source)],
            ['Destination', esc(t.destination)],
            ['Status', badge(t.status)],
            ['Planned start', esc(fmtDateTime(t.plannedStart))],
            ['Actual start', esc(fmtDateTime(t.actualStart))],
            ['Actual end', esc(fmtDateTime(t.actualEnd))],
            ['Start odometer', t.startOdometerKm === null ? null : fmtKm(t.startOdometerKm)],
            ['End odometer', t.endOdometerKm === null ? null : fmtKm(t.endOdometerKm)],
            ['Distance', fmtKm(t.distanceKm)],
            ['Cargo', esc(t.cargo)],
            ['Revenue', t.revenue === null ? null : fmtMoney(t.revenue)],
            ['Notes', esc(t.notes)],
        ]),
    });

    async function startTrip(t, reload) {
        try {
            await api(`/api/trips/${t.id}`, { method: 'PUT', body: { ...toRequest(t), status: 'IN_PROGRESS', actualStart: new Date().toISOString() } });
            toast('Trip started', 'ok');
            reload();
        } catch (err) {
            toast(err.message, 'error');
        }
    }

    function completeTrip(t, reload) {
        formDialog({
            title: `Complete trip ${t.source} → ${t.destination}`,
            submitLabel: 'Complete trip',
            fields: [
                { name: 'actualEnd', label: 'Arrived at', type: 'datetime', required: true },
                { name: 'startOdometerKm', label: 'Start odometer (km)', type: 'number', min: 0, step: '0.1' },
                { name: 'endOdometerKm', label: 'End odometer (km)', type: 'number', min: 0, step: '0.1' },
                { name: 'distanceKm', label: 'Distance (km)', type: 'number', min: 0, step: '0.1', hint: 'Leave empty to calculate from the odometer readings.' },
                { name: 'revenue', label: 'Revenue', type: 'number', min: 0, step: '0.01' },
            ],
            values: { ...t, actualEnd: new Date().toISOString() },
            onSubmit: async (v) => {
                await api(`/api/trips/${t.id}`, { method: 'PUT', body: { ...toRequest(t), ...v, status: 'COMPLETED' } });
                toast('Trip completed', 'ok');
                reload();
            },
        });
    }

    return () => page.destroy();
}

function tripFields(refs) {
    return [
        { name: 'vehicleId', label: 'Vehicle', type: 'select', required: true, numeric: true, options: refs.vehicleOptions,
            onChange: (value, form) => {
                // Default the driver to the vehicle's assigned driver.
                const vehicle = refs.vehicles.find((v) => String(v.id) === value);
                if (vehicle?.driverId && !form.elements.driverId.value) form.elements.driverId.value = vehicle.driverId;
            } },
        { name: 'driverId', label: 'Driver', type: 'select', numeric: true, options: refs.driverOptions, blankLabel: '— No driver —' },
        { name: 'source', label: 'From (source)', required: true, maxlength: 200, placeholder: 'Chennai' },
        { name: 'destination', label: 'To (destination)', required: true, maxlength: 200, placeholder: 'Madurai' },
        { name: 'status', label: 'Status', type: 'select', required: true, options: options(STATUSES) },
        { name: 'plannedStart', label: 'Planned start', type: 'datetime' },
        { name: 'actualStart', label: 'Actual start', type: 'datetime', hint: 'Set automatically when the trip starts.' },
        { name: 'actualEnd', label: 'Actual end', type: 'datetime', hint: 'Set automatically when the trip is completed.' },
        { name: 'startOdometerKm', label: 'Start odometer (km)', type: 'number', min: 0, step: '0.1' },
        { name: 'endOdometerKm', label: 'End odometer (km)', type: 'number', min: 0, step: '0.1' },
        { name: 'distanceKm', label: 'Distance (km)', type: 'number', min: 0, step: '0.1', hint: 'Calculated from the odometer readings if left empty.' },
        { name: 'cargo', label: 'Cargo', maxlength: 200 },
        { name: 'revenue', label: 'Revenue', type: 'number', min: 0, step: '0.01' },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
}
