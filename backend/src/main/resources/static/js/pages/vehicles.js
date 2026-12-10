import { api } from '../api.js';
import { crudPage } from '../crud.js';
import { hasPosition, locationText, speedText } from '../map.js';
import { refreshAlerts } from '../shell.js';
import {
    $, $$, avatarHtml, badge, confirmDialog, demoBadge, detailsDrawer, entityHtml, esc, fmtAgo, fmtKm, fmtNumber, formDialog, icon, kpiHtml, label, options, setKpi, toast,
} from '../ui.js';
import { kpiRow, liveByVehicle, loadSummary, pageHead } from './common.js';

const TYPES = ['TRUCK', 'TRAILER', 'TANKER', 'VAN', 'PICKUP', 'CAR', 'BUS', 'OTHER'];
const FUELS = ['DIESEL', 'PETROL', 'CNG', 'LPG', 'ELECTRIC', 'OTHER'];
const STATUSES = ['ACTIVE', 'IN_MAINTENANCE', 'INACTIVE'];
const OWNERSHIP = ['OWNED', 'LEASED', 'HIRED', 'FINANCED'];

/** Request body from a vehicle response (for quick actions that change one field). */
export const toRequest = (v, changes = {}) => ({
    registrationNumber: v.registrationNumber, name: v.name, vehicleType: v.vehicleType, make: v.make, model: v.model,
    manufactureYear: v.manufactureYear, fuelType: v.fuelType, capacityTonnes: v.capacityTonnes, odometerKm: v.odometerKm,
    traccarDeviceId: v.traccarDeviceId, gpsDeviceId: v.gpsDevice?.id ?? null, driverId: v.driver?.id ?? null, status: v.status, notes: v.notes, details: v.details, ...changes,
});

export function render(container, { meta }) {
    let live = { source: null, map: new Map() };

    const gpsCell = (v) => {
        const d = v.gpsDevice;
        if (!d && !v.traccarDeviceId) return '<span class="muted">Not linked</span>';
        const name = d ? esc(d.name) : `#${esc(v.traccarDeviceId)}`;
        if (d && d.registrationStatus === 'PENDING') return `${badge('PENDING')}<div class="entity-sub">${name}</div>`;
        const l = live.map.get(v.id);
        if (!l || l.status === 'NO_GPS') return `<span class="tag">${name}</span><div class="entity-sub">No GPS data yet</div>`;
        return `${badge(l.status)}${live.source === 'DEMO' ? demoBadge() : ''}<div class="entity-sub">${name} · ${esc(l.status === 'MOVING' ? speedText(l) : `Updated ${fmtAgo(l.lastFix || l.lastUpdate)}`)}</div>`;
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
            { name: 'archived', label: 'Records', options: [{ value: 'true', label: 'Archived' }], allLabel: 'Current' },
        ],
        rowLink: (v) => `#/vehicle?id=${v.id}`,
        columns: [
            { label: 'Vehicle', sort: 'registrationNumber', render: (v) => entityHtml({ title: esc(v.registrationNumber), sub: esc(v.name || ''), iconName: 'truck' }) },
            { label: 'Type', sort: 'type', render: (v) => `${esc(label(v.vehicleType))}<div class="entity-sub">${esc([v.make, v.model].filter(Boolean).join(' ') || label(v.fuelType))}</div>` },
            { label: 'Driver', render: (v) => (v.driver ? entityHtml({ title: esc(v.driver.name), sub: esc(v.driver.phone || ''), avatar: v.driver.name }) : '<span class="muted">Unassigned</span>') },
            { label: 'GPS', render: gpsCell },
            { label: 'Odometer', sort: 'odometer', className: 'num', render: (v) => fmtKm(v.odometerKm) },
            { label: 'Status', sort: 'status', render: (v) => badge(v.status) },
        ],
        rowActions: (v) => (v.archived ? [{ label: 'Restore', iconName: 'rotate-ccw', onClick: (item, reload) => restore(item, reload) }]
            : v.driver ? [] : [{ label: 'Assign', iconName: 'user-plus', onClick: (item, reload) => assignDriver(item, reload) }]),
        onDelete: (v, reload) => archiveOrDelete(v, reload),
        fields: vehicleFields,
        toForm: (v) => ({ ...v, driverId: v.driver?.id ?? null, gpsDeviceId: v.gpsDevice?.id ?? null }),
        defaults: () => ({ vehicleType: 'TRUCK', fuelType: 'DIESEL', status: 'ACTIVE' }),
        // Keep the current device link if the device list could not be loaded into the form.
        toRequest: (values, item) => ('gpsDeviceId' in values ? values
            : { ...values, gpsDeviceId: item?.gpsDevice?.id ?? null, traccarDeviceId: item?.traccarDeviceId ?? null }),
        onChange: () => { loadKpis(); refreshAlerts(); },
        view: (v, { edit, remove, canEdit, reload }) => {
            const l = live.map.get(v.id);
            const d = v.gpsDevice;
            const gpsRows = d || v.traccarDeviceId ? [
                ['Device', d ? `<a class="link" href="#/gps-device?id=${d.id}">${esc(d.name)}</a>${d.uniqueId ? ` <span class="muted mono">${esc(d.uniqueId)}</span>` : ''}${d.registrationStatus === 'PENDING' ? ` ${badge('PENDING')}` : ''}` : `<span class="tag">#${esc(v.traccarDeviceId)}</span>`],
                ['Live status', l ? `${badge(l.status)}${live.source === 'DEMO' ? demoBadge() : ''}` : '<span class="muted">No live data</span>'],
                ['Speed', l ? esc(speedText(l)) : null],
                ['Location', l ? esc(locationText(l)) : null],
                ['Last update', l?.lastUpdate ? esc(fmtAgo(l.lastUpdate)) : null],
            ] : [['Device', '<span class="muted">No GPS device linked. Use "Connect GPS device" below to add a tracker or phone.</span>']];
            const actions = [];
            actions.push({ label: 'Open vehicle page', iconName: 'external-link', onClick: () => { window.location.hash = `#/vehicle?id=${v.id}`; } });
            if (l && hasPosition(l)) actions.push({ label: 'Show on map', iconName: 'map-pin', onClick: () => { window.location.hash = `#/live?vehicle=${v.id}`; } });
            if (canEdit) {
                if (d) {
                    actions.push({ label: 'Replace device', iconName: 'refresh-cw', onClick: () => chooseDevice(v, reload) });
                    actions.push({ label: 'Unlink device', iconName: 'unlink', onClick: () => unlinkDevice(v, reload) });
                } else {
                    actions.push({ label: 'Connect GPS device', iconName: 'plug-zap', tone: 'primary', onClick: () => { window.location.hash = `#/gps-connect?vehicle=${v.id}`; } });
                    actions.push({ label: 'Select existing device', iconName: 'link', onClick: () => chooseDevice(v, reload) });
                }
                actions.push({ label: v.driver ? 'Change driver' : 'Assign driver', iconName: 'user-plus', onClick: () => assignDriver(v, reload) });
                actions.push({ label: 'Edit', iconName: 'pencil', tone: 'primary', onClick: edit });
                actions.push({ label: v.archived ? 'Delete' : 'Archive or delete', iconName: 'archive', tone: 'danger', onClick: remove });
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

    /** Link one of the unassigned GPS devices (or replace the current one). */
    async function chooseDevice(v, reload) {
        let devices;
        try {
            devices = (await api('/api/gps-devices/options')).filter((x) => x.id !== v.gpsDevice?.id);
        } catch (err) {
            toast(err.message, 'error');
            return;
        }
        if (!devices.length) {
            formDialog({
                title: `GPS device · ${v.registrationNumber}`,
                submitLabel: 'Connect a new device',
                intro: '<p class="form-intro">There are no unassigned GPS devices. Connect a new tracker or phone for this vehicle.</p>',
                fields: [],
                onSubmit: async () => { window.location.hash = `#/gps-connect?vehicle=${v.id}`; },
            });
            return;
        }
        formDialog({
            title: `${v.gpsDevice ? 'Replace' : 'Select'} GPS device · ${v.registrationNumber}`,
            submitLabel: v.gpsDevice ? 'Replace device' : 'Link device',
            intro: v.gpsDevice ? `<p class="form-intro">${esc(v.gpsDevice.name)} will be unlinked and kept in FleetPro with its history.</p>` : '',
            fields: [{
                name: 'gpsDeviceId', label: 'Unassigned GPS device', type: 'select', numeric: true, required: true, full: true,
                options: devices.map((x) => ({ value: x.id, label: `${x.name}${x.uniqueId ? ` · ${x.uniqueId}` : ''} (${label(x.state).toLowerCase()})` })),
            }],
            onSubmit: async ({ gpsDeviceId }) => {
                await api(`/api/gps-devices/${gpsDeviceId}/vehicle`, { method: 'POST', body: { vehicleId: v.id, replaceExisting: true } });
                toast('GPS device linked', 'success');
                reload();
                loadKpis();
            },
        });
    }

    /** Vehicles with trips, fuel or expenses are archived (history kept in reports); empty ones can be deleted. */
    async function archiveOrDelete(v, reload) {
        if (!v.archived) {
            if (!(await confirmDialog(`Archive ${v.registrationNumber}? It disappears from lists and pickers, its driver is unassigned and its GPS device unlinked. All history stays in reports, and you can restore it later.`,
                'Archive', { title: 'Archive vehicle', tone: 'primary' }))) return;
            try {
                await api(`/api/vehicles/${v.id}/archive`, { method: 'POST' });
                toast(`${v.registrationNumber} archived`, 'success');
                reload();
                loadKpis();
            } catch (err) {
                toast(err.message, 'error');
            }
            return;
        }
        if (!(await confirmDialog(`Delete ${v.registrationNumber} permanently? Only vehicles without any trips, fuel, expenses or services can be deleted.`, 'Delete', { title: 'Delete vehicle' }))) return;
        try {
            await api(`/api/vehicles/${v.id}`, { method: 'DELETE' });
            toast('Vehicle deleted', 'success');
            reload();
            loadKpis();
        } catch (err) {
            toast(err.message, 'error');
        }
    }

    async function restore(v, reload) {
        try {
            await api(`/api/vehicles/${v.id}/restore`, { method: 'POST' });
            toast(`${v.registrationNumber} restored`, 'success');
            reload();
            loadKpis();
        } catch (err) {
            toast(err.message, 'error');
        }
    }

    async function unlinkDevice(v, reload) {
        if (!(await confirmDialog(`Unlink ${v.gpsDevice.name} from ${v.registrationNumber}? The vehicle stops showing live positions until another device is linked. History is kept.`,
            'Unlink', { title: 'Unlink GPS device', tone: 'primary' }))) return;
        try {
            await api(`/api/gps-devices/${v.gpsDevice.id}/vehicle`, { method: 'DELETE' });
            toast('GPS device unlinked', 'success');
            reload();
            loadKpis();
        } catch (err) {
            toast(err.message, 'error');
        }
    }

    const kpiRoot = $('[data-summary]', container);
    async function loadKpis() {
        try {
            const { vehicles: s } = await loadSummary();
            const pct = (n) => (s.total ? `${Math.round((n / s.total) * 100)}% of fleet` : 'No vehicles yet');
            setKpi(kpiRoot, 'total', fmtNumber(s.total), `${fmtNumber(s.inactive)} inactive`);
            setKpi(kpiRoot, 'active', fmtNumber(s.active), pct(s.active));
            setKpi(kpiRoot, 'maint', fmtNumber(s.inMaintenance), pct(s.inMaintenance));
            setKpi(kpiRoot, 'gps', fmtNumber(s.gpsLinked), s.total ? `${fmtNumber(s.total - s.gpsLinked)} without GPS` : 'Connect GPS devices');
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

    // FleetPro GPS devices: unassigned ones plus the vehicle's own. New devices are added with the connect wizard.
    let deviceField;
    try {
        const devices = await api('/api/gps-devices/options', { query: vehicle ? { vehicleId: vehicle.id } : {} });
        deviceField = {
            name: 'gpsDeviceId', label: 'GPS device', type: 'select', numeric: true, blankLabel: '— No GPS device —', full: true,
            options: devices.map((d) => ({ value: d.id, label: `${d.name}${d.uniqueId ? ` · ${d.uniqueId}` : ''} (${label(d.state).toLowerCase()})` })),
            hint: devices.length ? 'Only devices not linked to another vehicle are listed. To add a new tracker or phone, use GPS Devices → Connect device.'
                : 'No unassigned GPS devices. Add one with GPS Devices → Connect device.',
        };
    } catch {
        deviceField = { type: 'section', label: 'GPS devices could not be loaded; the current link is kept.' };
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
        { type: 'section', label: 'Ownership & registration' },
        { name: 'details.ownershipType', label: 'Ownership', type: 'select', options: options(OWNERSHIP) },
        { name: 'details.ownerName', label: 'Registered owner', maxlength: 150 },
        { name: 'details.chassisNumber', label: 'Chassis number', maxlength: 40 },
        { name: 'details.engineNumber', label: 'Engine number', maxlength: 40 },
        { name: 'details.registrationDate', label: 'Registration date', type: 'date' },
        { name: 'details.registrationExpiry', label: 'Registration valid until', type: 'date' },
        { name: 'details.purchaseDate', label: 'Purchase date', type: 'date' },
        { name: 'details.purchasePrice', label: 'Purchase price (₹)', type: 'number', min: 0, step: '0.01' },
        { type: 'section', label: 'Insurance' },
        { name: 'details.insuranceProvider', label: 'Insurer', maxlength: 120 },
        { name: 'details.insurancePolicyNumber', label: 'Policy number', maxlength: 60 },
        { name: 'details.insuranceExpiry', label: 'Insurance valid until', type: 'date', hint: 'Reminders appear 30 days before. Upload the policy under Documents.' },
        { type: 'section', label: 'Assignment & GPS' },
        deviceField,
        { name: 'driverId', label: 'Assigned driver', type: 'select', numeric: true, options: driverOptions, blankLabel: '— No driver —' },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
}
