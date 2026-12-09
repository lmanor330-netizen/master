import { api } from '../api.js';
import { crudPage } from '../crud.js';
import { hasPosition, locationText, speedText } from '../map.js';
import { refreshAlerts } from '../shell.js';
import {
    $, $$, avatarHtml, badge, demoBadge, detailsDrawer, entityHtml, esc, fmtAgo, fmtKm, fmtNumber, formDialog, icon, kpiHtml, label, options, setKpi, state, toast,
} from '../ui.js';
import { kpiRow, liveByVehicle, loadSummary, pageHead } from './common.js';

const TYPES = ['TRUCK', 'TRAILER', 'TANKER', 'VAN', 'PICKUP', 'CAR', 'BUS', 'OTHER'];
const FUELS = ['DIESEL', 'PETROL', 'CNG', 'LPG', 'ELECTRIC', 'OTHER'];
const STATUSES = ['ACTIVE', 'IN_MAINTENANCE', 'INACTIVE'];

/** Request body from a vehicle response (for quick actions that change one field). */
const toRequest = (v, changes = {}) => ({
    registrationNumber: v.registrationNumber, name: v.name, vehicleType: v.vehicleType, make: v.make, model: v.model,
    manufactureYear: v.manufactureYear, fuelType: v.fuelType, capacityTonnes: v.capacityTonnes, odometerKm: v.odometerKm,
    traccarDeviceId: v.traccarDeviceId, driverId: v.driver?.id ?? null, status: v.status, notes: v.notes, ...changes,
});

export function render(container, { meta }) {
    let live = { source: null, map: new Map() };

    const gpsCell = (v) => {
        if (!v.traccarDeviceId) return '<span class="muted">Not linked</span>';
        const l = live.map.get(v.id);
        if (!l) return `<span class="tag">#${esc(v.traccarDeviceId)}</span>`;
        return `${badge(l.status)}${live.source === 'DEMO' ? demoBadge() : ''}<div class="entity-sub">${esc(l.status === 'MOVING' ? speedText(l) : `Updated ${fmtAgo(l.lastUpdate)}`)}</div>`;
    };

    const summaryKpis = kpiRow([
        kpiHtml({ label: 'Total vehicles', key: 'total', iconName: 'truck', tone: 'info', loading: true, button: true }),
        kpiHtml({ label: 'Active', key: 'active', iconName: 'circle-check', tone: 'success', loading: true, button: true }),
        kpiHtml({ label: 'In maintenance', key: 'maint', iconName: 'wrench', tone: 'warning', loading: true, button: true }),
        kpiHtml({ label: 'GPS linked', key: 'gps', iconName: 'satellite', tone: 'violet', loading: true, button: true }),
        kpiHtml({ label: 'Driver assigned', key: 'driver', iconName: 'users', tone: 'neutral', loading: true }),
    ], 'data-summary');

    const page = crudPage(container, {
        before: pageHead(meta) + summaryKpis,
        endpoint: '/api/vehicles',
        singular: 'vehicle',
        plural: 'vehicles',
        emptyIcon: 'truck',
        searchPlaceholder: 'Search registration, name, make, model…',
        defaultSort: 'registrationNumber,asc',
        filters: [
            { name: 'status', label: 'Status', options: options(STATUSES) },
            { name: 'type', label: 'Type', options: options(TYPES) },
            { name: 'hasGps', label: 'GPS', options: [{ value: 'true', label: 'Linked' }, { value: 'false', label: 'Not linked' }] },
        ],
        columns: [
            { label: 'Vehicle', sort: 'registrationNumber', render: (v) => entityHtml({ title: esc(v.registrationNumber), sub: esc(v.name || ''), iconName: 'truck' }) },
            { label: 'Type', sort: 'type', render: (v) => `${esc(label(v.vehicleType))}<div class="entity-sub">${esc([v.make, v.model].filter(Boolean).join(' ') || label(v.fuelType))}</div>` },
            { label: 'Driver', render: (v) => (v.driver ? entityHtml({ title: esc(v.driver.name), sub: esc(v.driver.phone || ''), avatar: v.driver.name }) : '<span class="muted">Unassigned</span>') },
            { label: 'GPS', render: gpsCell },
            { label: 'Odometer', sort: 'odometer', className: 'num', render: (v) => fmtKm(v.odometerKm) },
            { label: 'Status', sort: 'status', render: (v) => badge(v.status) },
        ],
        rowActions: (v) => (v.driver ? [] : [{ label: 'Assign', iconName: 'user-plus', onClick: (item, reload) => assignDriver(item, reload) }]),
        fields: vehicleFields,
        toForm: (v) => ({ ...v, driverId: v.driver?.id ?? null }),
        defaults: () => ({ vehicleType: 'TRUCK', fuelType: 'DIESEL', status: 'ACTIVE' }),
        onChange: () => { loadKpis(); refreshAlerts(); },
        view: (v, { edit, remove, canEdit, reload }) => {
            const l = live.map.get(v.id);
            const gpsRows = v.traccarDeviceId ? [
                ['Device', `<span class="tag">#${esc(v.traccarDeviceId)}</span>`],
                ['Live status', l ? `${badge(l.status)}${live.source === 'DEMO' ? demoBadge() : ''}` : '<span class="muted">No live data</span>'],
                ['Speed', l ? esc(speedText(l)) : null],
                ['Location', l ? esc(locationText(l)) : null],
                ['Last update', l?.lastUpdate ? esc(fmtAgo(l.lastUpdate)) : null],
            ] : [['Device', '<span class="muted">No GPS device linked. Edit the vehicle to link a Traccar device.</span>']];
            const actions = [];
            if (l && hasPosition(l)) actions.push({ label: 'Show on map', iconName: 'map-pin', onClick: () => { window.location.hash = `#/live?vehicle=${v.id}`; } });
            if (canEdit) {
                actions.push({ label: v.driver ? 'Change driver' : 'Assign driver', iconName: 'user-plus', onClick: () => assignDriver(v, reload) });
                actions.push({ label: 'Edit', iconName: 'pencil', tone: 'primary', onClick: edit });
                actions.push({ label: 'Delete', iconName: 'trash-2', tone: 'danger', onClick: remove });
            }
            return detailsDrawerFor(v, gpsRows, actions);
        },
    });

    async function assignDriver(v, reload) {
        const [drivers, vehicles] = await Promise.all([api('/api/drivers/options'), api('/api/vehicles/options')]);
        const assigned = new Map(vehicles.filter((x) => x.driverId && x.id !== v.id).map((x) => [x.driverId, x.registrationNumber]));
        formDialog({
            title: `Assign driver · ${v.registrationNumber}`,
            submitLabel: 'Save assignment',
            fields: [{
                name: 'driverId', label: 'Driver', type: 'select', numeric: true, blankLabel: '— No driver —', full: true,
                options: drivers.map((d) => ({ value: d.id, label: `${d.name}${assigned.has(d.id) ? ` — currently on ${assigned.get(d.id)}` : ''}${d.status !== 'ACTIVE' ? ` (${label(d.status).toLowerCase()})` : ''}` })),
                hint: 'Choosing a driver who is on another vehicle moves them to this one.',
            }],
            values: { driverId: v.driver?.id ?? null },
            onSubmit: async ({ driverId }) => {
                await api(`/api/vehicles/${v.id}`, { method: 'PUT', body: toRequest(v, { driverId }) });
                toast(driverId ? 'Driver assigned' : 'Driver unassigned', 'success');
                reload();
                loadKpis();
            },
        });
    }

    const kpiRoot = $('[data-summary]', container);
    async function loadKpis() {
        try {
            const { vehicles: s } = await loadSummary();
            const pct = (n) => (s.total ? `${Math.round((n / s.total) * 100)}% of fleet` : 'No vehicles yet');
            setKpi(kpiRoot, 'total', fmtNumber(s.total), `${fmtNumber(s.inactive)} inactive`);
            setKpi(kpiRoot, 'active', fmtNumber(s.active), pct(s.active));
            setKpi(kpiRoot, 'maint', fmtNumber(s.inMaintenance), pct(s.inMaintenance));
            setKpi(kpiRoot, 'gps', fmtNumber(s.gpsLinked), s.total ? `${fmtNumber(s.total - s.gpsLinked)} without GPS` : 'Link Traccar devices');
            setKpi(kpiRoot, 'driver', fmtNumber(s.withDriver), s.total ? `${fmtNumber(s.total - s.withDriver)} unassigned` : '—');
        } catch {
            $$('[data-kpi] [data-value]', kpiRoot).forEach((el) => { el.textContent = '—'; });
            $$('[data-kpi] [data-sub]', kpiRoot).forEach((el) => { el.textContent = 'Unavailable'; });
        }
    }
    // KPI cards double as quick filters
    const quick = {
        total: { status: '', hasGps: '', type: '' }, active: { status: 'ACTIVE' }, maint: { status: 'IN_MAINTENANCE' }, gps: { hasGps: 'true' },
    };
    kpiRoot.addEventListener('click', (e) => {
        const k = e.target.closest('[data-kpi]')?.dataset.kpi;
        if (quick[k]) page.setFilters(quick[k]);
    });

    loadKpis();
    liveByVehicle().then((l) => {
        live = l;
        page.reload();
    });
    return () => page.destroy();
}

function detailsDrawerFor(v, gpsRows, actions) {
    detailsDrawer({
        title: 'Vehicle details',
        hero: {
            lead: `<span class="entity-icon lg">${icon('truck')}</span>`,
            title: esc(v.registrationNumber),
            sub: esc([v.name, label(v.vehicleType), [v.make, v.model].filter(Boolean).join(' ')].filter(Boolean).join(' · ')),
            badges: badge(v.status),
        },
        sections: [
            { title: 'Vehicle', rows: [
                ['Registration', esc(v.registrationNumber)],
                ['Name / fleet no.', esc(v.name)],
                ['Type', esc(label(v.vehicleType))],
                ['Make / model', esc([v.make, v.model].filter(Boolean).join(' '))],
                ['Year', esc(v.manufactureYear)],
                ['Fuel', esc(label(v.fuelType))],
                ['Capacity', v.capacityTonnes === null ? null : `${fmtNumber(v.capacityTonnes, 1)} t`],
                ['Odometer', fmtKm(v.odometerKm)],
            ] },
            { title: 'Driver', rows: [
                ['Assigned driver', v.driver ? `<div class="entity">${avatarHtml(v.driver.name)}<div class="entity-text"><span class="entity-title">${esc(v.driver.name)}</span><span class="entity-sub">${esc(v.driver.phone || '')}</span></div></div>` : '<span class="muted">Unassigned</span>'],
            ] },
            { title: 'GPS tracking', rows: gpsRows },
            { title: 'Notes', rows: [['Notes', esc(v.notes)]] },
        ],
        actions,
    });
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
        { type: 'section', label: 'Vehicle' },
        { name: 'registrationNumber', label: 'Registration number', required: true, maxlength: 30, placeholder: 'TN 01 AB 1234' },
        { name: 'name', label: 'Name / fleet number', maxlength: 100 },
        { name: 'vehicleType', label: 'Type', type: 'select', required: true, options: options(TYPES) },
        { name: 'fuelType', label: 'Fuel', type: 'select', required: true, options: options(FUELS) },
        { name: 'make', label: 'Make', maxlength: 60, placeholder: 'Tata' },
        { name: 'model', label: 'Model', maxlength: 60, placeholder: 'Ultra 1918' },
        { name: 'manufactureYear', label: 'Year', type: 'number', min: 1950, max: 2100, step: 1 },
        { name: 'capacityTonnes', label: 'Capacity (tonnes)', type: 'number', min: 0, step: '0.01' },
        { name: 'odometerKm', label: 'Odometer (km)', type: 'number', min: 0, step: '0.1', hint: 'Updated automatically from trips, fuel and services.' },
        { name: 'status', label: 'Status', type: 'select', required: true, options: options(STATUSES) },
        { type: 'section', label: 'Assignment & GPS' },
        deviceField,
        { name: 'driverId', label: 'Assigned driver', type: 'select', numeric: true, options: driverOptions, blankLabel: '— No driver —' },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
}
