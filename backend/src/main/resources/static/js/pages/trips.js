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
    finance: t.finance,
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
            { label: 'Profit', sort: 'revenue', className: 'num', render: (t) => (t.revenue === null ? '<span class="muted">—</span>'
                : `<span class="${Number(t.profit?.netProfit) < 0 ? 'text-error' : ''}">${fmtMoney(t.profit?.netProfit)}</span><div class="entity-sub">of ${fmtMoney(t.revenue, { compact: true })}</div>`) },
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
                { title: 'Distance', rows: [
                    ['Planned distance', t.finance?.plannedDistanceKm == null ? null : fmtKm(t.finance.plannedDistanceKm)],
                    ['Start odometer', t.startOdometerKm === null ? null : fmtKm(t.startOdometerKm)],
                    ['End odometer', t.endOdometerKm === null ? null : fmtKm(t.endOdometerKm)],
                    ['Distance', t.distanceKm === null ? null : `${fmtKm(t.distanceKm)} <span class="muted">${esc(DISTANCE_SOURCE[t.finance?.distanceSource] || '')}</span>`],
                ] },
                { title: 'Customer & load', rows: [
                    ['Customer', esc(t.finance?.customerName)],
                    ['Load', t.finance?.loadWeightTonnes == null ? null : `${fmtNumber(t.finance.loadWeightTonnes, 2)} t`],
                ] },
                { title: 'Money', rows: moneyRows(t) },
                { title: 'Notes', rows: [['Cargo', esc(t.cargo)], ['Notes', esc(t.notes)]] },
            ],
            actions: canEdit ? [
                ...(t.status === 'PLANNED' ? [{ label: 'Start trip', iconName: 'play', tone: 'primary', onClick: () => startTrip(t, reload) }] : []),
                ...(t.status === 'IN_PROGRESS' ? [{ label: 'Complete trip', iconName: 'check', tone: 'primary', onClick: () => completeTrip(t, reload) }] : []),
                ...(t.status === 'PLANNED' || t.status === 'IN_PROGRESS' ? [{ label: 'Cancel trip', iconName: 'circle-x', onClick: () => cancelTrip(t, reload) }] : []),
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
            await api(`/api/trips/${t.id}/start`, { method: 'POST', body: { at: now.toISOString() } });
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
                { name: 'revenue', label: 'Revenue (₹)', type: 'number', min: 0, step: '0.01' },
                { name: 'amountReceived', label: 'Amount received (₹)', type: 'number', min: 0, step: '0.01' },
                { name: 'endOdometerKm', label: 'End odometer (km)', type: 'number', min: 0, step: '0.1', hint: t.startOdometerKm !== null ? `Started at ${fmtKm(t.startOdometerKm)}` : '' },
                { name: 'distanceKm', label: 'Distance (km)', type: 'number', min: 0, step: '0.1', hint: 'Leave empty to calculate from the odometer readings.' },
            ],
            values: { ...t, amountReceived: t.finance?.amountReceived, actualEnd: new Date().toISOString() },
            onSubmit: async (v) => {
                // Completing within the minute it started: the input drops seconds, so use the current time.
                if (t.actualStart && new Date(v.actualEnd) <= new Date(t.actualStart)
                    && Math.abs(new Date(v.actualEnd) - new Date(t.actualStart)) < 60000) {
                    v.actualEnd = new Date(Math.max(Date.now(), new Date(t.actualStart).getTime() + 1000)).toISOString();
                }
                await api(`/api/trips/${t.id}/complete`, { method: 'POST', body: {
                    at: v.actualEnd, endOdometerKm: v.endOdometerKm, distanceKm: v.distanceKm, revenue: v.revenue, amountReceived: v.amountReceived } });
                toast('Trip completed', 'success');
                reload();
                loadKpis();
            },
        });
    }

    async function cancelTrip(t, reload) {
        if (!(await confirmDialog(`Cancel trip #${t.id} (${t.source} → ${t.destination})? It stays in the trip list as cancelled.`, 'Cancel trip', { title: 'Cancel trip' }))) return;
        try {
            await api(`/api/trips/${t.id}/cancel`, { method: 'POST' });
            toast('Trip cancelled', 'success');
            reload();
            loadKpis();
        } catch (err) {
            toast(err.message, 'error');
        }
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

const DISTANCE_SOURCE = { MANUAL: 'entered manually', ODOMETER: 'from odometer readings', GPS: 'from GPS route history' };

/** Trip money: revenue, each cost, profit and what the customer still owes. */
function moneyRows(t) {
    const f = t.finance || {};
    const p = t.profit || {};
    const m = (v) => (v === null || v === undefined ? null : fmtMoney(v));
    const profitTone = Number(p.netProfit) < 0 ? 'text-error' : 'text-success';
    return [
        ['Revenue', m(t.revenue)],
        ['Fuel (on trip)', m(f.fuelCost)],
        ['Toll', m(f.tollCost)],
        ['Driver allowance', m(f.driverAllowance)],
        ['Loading', m(f.loadingCost)],
        ['Unloading', m(f.unloadingCost)],
        ['Other costs', m(f.otherCost)],
        ['Linked fuel bills', Number(p.linkedFuel) ? m(p.linkedFuel) : null],
        ['Linked expenses', Number(p.linkedExpenses) ? m(p.linkedExpenses) : null],
        ['Total cost', m(p.totalCost)],
        ['Net profit', p.netProfit === undefined ? null : `<strong class="${profitTone}">${fmtMoney(p.netProfit)}</strong>`],
        ['Cost per km', p.costPerKm == null ? null : `${fmtMoney(p.costPerKm)}/km`],
        ['Advance to driver', m(f.advancePaid)],
        ['Received', m(f.amountReceived)],
        ['Outstanding', p.outstanding == null ? null : (Number(p.outstanding) > 0 ? `<strong class="text-warning">${fmtMoney(p.outstanding)}</strong>` : fmtMoney(0))],
    ];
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
        { name: 'finance.plannedDistanceKm', label: 'Planned distance (km)', type: 'number', min: 0, step: '0.1' },
        { type: 'section', label: 'Customer & load' },
        { name: 'finance.customerName', label: 'Customer', maxlength: 150 },
        { name: 'finance.loadWeightTonnes', label: 'Load weight (tonnes)', type: 'number', min: 0, step: '0.01' },
        { type: 'section', label: 'Revenue & trip costs (₹)' },
        { name: 'revenue', label: 'Freight / revenue', type: 'number', min: 0, step: '0.01' },
        { name: 'finance.amountReceived', label: 'Amount received', type: 'number', min: 0, step: '0.01' },
        { name: 'finance.fuelCost', label: 'Fuel', type: 'number', min: 0, step: '0.01', hint: 'Leave empty if you record fuel bills under Fuel linked to this trip — never both.' },
        { name: 'finance.tollCost', label: 'Toll', type: 'number', min: 0, step: '0.01' },
        { name: 'finance.driverAllowance', label: 'Driver allowance (bata)', type: 'number', min: 0, step: '0.01' },
        { name: 'finance.loadingCost', label: 'Loading', type: 'number', min: 0, step: '0.01' },
        { name: 'finance.unloadingCost', label: 'Unloading', type: 'number', min: 0, step: '0.01' },
        { name: 'finance.otherCost', label: 'Other costs', type: 'number', min: 0, step: '0.01' },
        { name: 'finance.advancePaid', label: 'Advance to driver', type: 'number', min: 0, step: '0.01', hint: 'Cash given for trip costs; not counted as an extra cost.' },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
}
