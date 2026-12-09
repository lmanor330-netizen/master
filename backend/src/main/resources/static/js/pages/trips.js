import { api } from '../api.js';
import { crudPage, emptyRefs, lookups } from '../crud.js';
import {
    $, avatarHtml, badge, change, confirmDialog, deltaHtml, detailsDrawer, entityHtml, esc, fmtDateTime, fmtDuration, fmtKm, fmtMoney,
    fmtNumber, formDialog, icon, kpiHtml, options, setKpi, toast, vehicleLabel,
} from '../ui.js';
import { kpiRow, loadSummary, monthToDate, pageHead } from './common.js';

const STATUSES = ['PLANNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED'];

const toRequest = (t) => ({
    vehicleId: t.vehicle.id, driverId: t.driver?.id ?? null, source: t.source, destination: t.destination,
    plannedStart: t.plannedStart, actualStart: t.actualStart, actualEnd: t.actualEnd, startOdometerKm: t.startOdometerKm,
    endOdometerKm: t.endOdometerKm, distanceKm: t.distanceKm, cargo: t.cargo, revenue: t.revenue, status: t.status, notes: t.notes,
});

const routeHtml = (t) => `<div class="route"><span class="route-stop from">${esc(t.source)}</span><span class="route-stop to">${esc(t.destination)}</span></div>`;

function durationText(t) {
    if (t.status === 'IN_PROGRESS' && t.actualStart) return `${fmtDuration(t.actualStart, new Date().toISOString())} so far`;
    return fmtDuration(t.actualStart, t.actualEnd);
}

export async function render(container, { meta, params }) {
    let refs;
    try {
        refs = await lookups();
    } catch (err) {
        refs = emptyRefs;
        toast(`Vehicle list unavailable: ${err.message}`, 'error');
    }

    const summaryKpis = kpiRow([
        kpiHtml({ label: 'Planned', key: 'planned', iconName: 'calendar-clock', tone: 'info', loading: true, button: true }),
        kpiHtml({ label: 'In progress', key: 'progress', iconName: 'navigation', tone: 'success', loading: true, button: true }),
        kpiHtml({ label: 'Completed', key: 'completed', iconName: 'circle-check', tone: 'neutral', loading: true, button: true }),
        kpiHtml({ label: 'Distance this month', key: 'distance', iconName: 'milestone', tone: 'violet', loading: true }),
        kpiHtml({ label: 'Revenue this month', key: 'revenue', iconName: 'banknote', tone: 'success', loading: true }),
    ], 'data-summary');

    const page = crudPage(container, {
        before: pageHead(meta) + summaryKpis,
        endpoint: '/api/trips',
        singular: 'trip',
        plural: 'trips',
        emptyIcon: 'route',
        searchPlaceholder: 'Search source, destination, cargo, vehicle…',
        defaultSort: 'plannedStart,desc',
        filters: [
            { name: 'status', label: 'Status', options: options(STATUSES), initial: params.get('status') || '' },
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'from', label: 'From', type: 'date' },
            { name: 'to', label: 'To', type: 'date' },
        ],
        columns: [
            { label: 'Trip', sort: 'id', render: (t) => `<span class="tag">#${t.id}</span>` },
            { label: 'Route', sort: 'destination', render: routeHtml },
            { label: 'Vehicle / driver', sort: 'vehicle', render: (t) => entityHtml({ title: esc(t.vehicle.registrationNumber), sub: esc(t.driver?.name || 'No driver'), iconName: 'truck' }) },
            { label: 'Start', sort: 'plannedStart', render: (t) => `${esc(fmtDateTime(t.actualStart || t.plannedStart))}<div class="entity-sub">${t.actualStart ? 'Started' : t.plannedStart ? 'Planned' : ''}</div>` },
            { label: 'Duration', render: (t) => esc(durationText(t)) },
            { label: 'Distance', sort: 'distance', className: 'num', render: (t) => fmtKm(t.distanceKm) },
            { label: 'Status', sort: 'status', render: (t) => badge(t.status) },
        ],
        rowActions: (t) => [
            ...(t.status === 'PLANNED' ? [{ label: 'Start', iconName: 'play', onClick: startTrip }] : []),
            ...(t.status === 'IN_PROGRESS' ? [{ label: 'Complete', iconName: 'check', onClick: completeTrip }] : []),
        ],
        fields: async () => tripFields(refs),
        toForm: (t) => ({ ...t, vehicleId: t.vehicle.id, driverId: t.driver?.id ?? null }),
        defaults: () => ({ status: 'PLANNED' }),
        onChange: () => loadKpis(),
        view: (t, { edit, remove, canEdit, reload }) => detailsDrawer({
            title: `Trip #${t.id}`,
            hero: { lead: `<span class="entity-icon lg">${icon('route')}</span>`, title: `${esc(t.source)} → ${esc(t.destination)}`, sub: esc(t.cargo || ''), badges: badge(t.status) },
            sections: [
                { title: 'Assignment', rows: [
                    ['Vehicle', esc(vehicleLabel(t.vehicle))],
                    ['Driver', t.driver ? `<div class="entity">${avatarHtml(t.driver.name)}<div class="entity-text"><span class="entity-title">${esc(t.driver.name)}</span><span class="entity-sub">${esc(t.driver.phone || '')}</span></div></div>` : null],
                ] },
                { title: 'Schedule', rows: [
                    ['Planned start', esc(fmtDateTime(t.plannedStart))],
                    ['Actual start', esc(fmtDateTime(t.actualStart))],
                    ['Actual end', esc(fmtDateTime(t.actualEnd))],
                    ['Duration', esc(durationText(t))],
                ] },
                { title: 'Distance & revenue', rows: [
                    ['Start odometer', t.startOdometerKm === null ? null : fmtKm(t.startOdometerKm)],
                    ['End odometer', t.endOdometerKm === null ? null : fmtKm(t.endOdometerKm)],
                    ['Distance', fmtKm(t.distanceKm)],
                    ['Revenue', t.revenue === null ? null : fmtMoney(t.revenue)],
                ] },
                { title: 'Notes', rows: [['Cargo', esc(t.cargo)], ['Notes', esc(t.notes)]] },
            ],
            actions: canEdit ? [
                ...(t.status === 'PLANNED' ? [{ label: 'Start trip', iconName: 'play', tone: 'primary', onClick: () => startTrip(t, reload) }] : []),
                ...(t.status === 'IN_PROGRESS' ? [{ label: 'Complete trip', iconName: 'check', tone: 'primary', onClick: () => completeTrip(t, reload) }] : []),
                { label: 'Edit', iconName: 'pencil', onClick: edit },
                { label: 'Delete', iconName: 'trash-2', tone: 'danger', onClick: remove },
            ] : [],
        }),
    });

    async function startTrip(t, reload) {
        if (!(await confirmDialog(`Start trip #${t.id} from ${t.source} to ${t.destination} now?`, 'Start trip', { title: 'Start trip', tone: 'primary' }))) return;
        try {
            // Minute precision, matching the date-time inputs used to edit and complete trips.
            const now = new Date();
            now.setSeconds(0, 0);
            await api(`/api/trips/${t.id}`, { method: 'PUT', body: { ...toRequest(t), status: 'IN_PROGRESS', actualStart: now.toISOString() } });
            toast('Trip started', 'success');
            reload();
            loadKpis();
        } catch (err) {
            toast(err.message, 'error');
        }
    }

    function completeTrip(t, reload) {
        formDialog({
            title: `Complete trip #${t.id}`,
            intro: `<p class="muted form-intro">${esc(t.source)} → ${esc(t.destination)} · ${esc(t.vehicle.registrationNumber)}</p>`,
            submitLabel: 'Complete trip',
            fields: [
                { name: 'actualEnd', label: 'Arrived at', type: 'datetime', required: true },
                { name: 'revenue', label: 'Revenue', type: 'number', min: 0, step: '0.01' },
                { name: 'startOdometerKm', label: 'Start odometer (km)', type: 'number', min: 0, step: '0.1' },
                { name: 'endOdometerKm', label: 'End odometer (km)', type: 'number', min: 0, step: '0.1' },
                { name: 'distanceKm', label: 'Distance (km)', type: 'number', min: 0, step: '0.1', full: true, hint: 'Leave empty to calculate from the odometer readings.' },
            ],
            values: { ...t, actualEnd: new Date().toISOString() },
            onSubmit: async (v) => {
                // Completing within the minute it started: the input drops seconds, so use the current time.
                if (t.actualStart && new Date(v.actualEnd) <= new Date(t.actualStart)
                    && Math.abs(new Date(v.actualEnd) - new Date(t.actualStart)) < 60000) {
                    v.actualEnd = new Date(Math.max(Date.now(), new Date(t.actualStart).getTime() + 1000)).toISOString();
                }
                await api(`/api/trips/${t.id}`, { method: 'PUT', body: { ...toRequest(t), ...v, status: 'COMPLETED' } });
                toast('Trip completed', 'success');
                reload();
                loadKpis();
            },
        });
    }

    const kpiRoot = $('[data-summary]', container);
    async function loadKpis() {
        try {
            const [{ trips: s }, mtd] = await Promise.all([loadSummary(), monthToDate()]);
            setKpi(kpiRoot, 'planned', fmtNumber(s.planned), 'Waiting to start');
            setKpi(kpiRoot, 'progress', fmtNumber(s.inProgress), 'On the road now');
            setKpi(kpiRoot, 'completed', fmtNumber(s.completed), `${fmtNumber(s.cancelled)} cancelled`);
            setKpi(kpiRoot, 'distance', fmtKm(mtd.cur.util.distanceKm), deltaHtml(change(mtd.cur.util.distanceKm, mtd.prev.util.distanceKm), { higherIsGood: true }) || 'Month to date');
            setKpi(kpiRoot, 'revenue', fmtMoney(mtd.cur.util.revenue, { compact: true }), deltaHtml(change(mtd.cur.util.revenue, mtd.prev.util.revenue), { higherIsGood: true }) || 'Month to date');
        } catch {
            kpiRoot.querySelectorAll('[data-value]').forEach((el) => { el.textContent = '—'; });
        }
    }
    const quick = { planned: 'PLANNED', progress: 'IN_PROGRESS', completed: 'COMPLETED' };
    kpiRoot.addEventListener('click', (e) => {
        const k = e.target.closest('[data-kpi]')?.dataset.kpi;
        if (quick[k]) page.setFilters({ status: quick[k] });
    });
    loadKpis();
    return () => page.destroy();
}

function tripFields(refs) {
    return [
        { type: 'section', label: 'Route' },
        { name: 'source', label: 'From (source)', required: true, maxlength: 200, placeholder: 'Chennai' },
        { name: 'destination', label: 'To (destination)', required: true, maxlength: 200, placeholder: 'Madurai' },
        { name: 'vehicleId', label: 'Vehicle', type: 'select', required: true, numeric: true, options: refs.vehicleOptions,
            onChange: (value, form) => {
                // Default the driver to the vehicle's assigned driver.
                const vehicle = refs.vehicles.find((v) => String(v.id) === value);
                if (vehicle?.driverId && !form.elements.driverId.value) form.elements.driverId.value = vehicle.driverId;
            } },
        { name: 'driverId', label: 'Driver', type: 'select', numeric: true, options: refs.driverOptions, blankLabel: '— No driver —' },
        { name: 'cargo', label: 'Cargo', maxlength: 200 },
        { name: 'status', label: 'Status', type: 'select', required: true, options: options(STATUSES) },
        { type: 'section', label: 'Schedule' },
        { name: 'plannedStart', label: 'Planned start', type: 'datetime' },
        { name: 'actualStart', label: 'Actual start', type: 'datetime', hint: 'Set automatically when the trip starts.' },
        { name: 'actualEnd', label: 'Actual end', type: 'datetime', hint: 'Set automatically when the trip is completed.' },
        { type: 'section', label: 'Distance & revenue' },
        { name: 'startOdometerKm', label: 'Start odometer (km)', type: 'number', min: 0, step: '0.1' },
        { name: 'endOdometerKm', label: 'End odometer (km)', type: 'number', min: 0, step: '0.1' },
        { name: 'distanceKm', label: 'Distance (km)', type: 'number', min: 0, step: '0.1', hint: 'Calculated from the odometer readings if left empty.' },
        { name: 'revenue', label: 'Revenue', type: 'number', min: 0, step: '0.01' },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
}
