import { barChart, lineChart, monthLabel } from '../charts.js';
import { can, crudPage, emptyRefs, lookups } from '../crud.js';
import {
    $, change, deltaHtml, detailsDrawer, entityHtml, esc, fmtDate, fmtKm, fmtLitres, fmtMoney, fmtNumber, icon, kpiHtml, options, setKpi, todayIso,
    toast, vehicleLabel,
} from '../ui.js';
import { PAYMENT_METHODS, chartCard, chartSet, kpiRow, loadTrends, monthToDate, moneyCompact, pageHead } from './common.js';

const mileageText = (v) => (v === null || v === undefined ? '—' : `${fmtNumber(v, 2)} km/L`);

export async function render(container, { meta }) {
    let refs;
    try {
        refs = await lookups();
    } catch (err) {
        refs = emptyRefs;
        toast(`Vehicle list unavailable: ${err.message}`, 'error');
    }
    const charts = chartSet();
    let alive = true;

    const before = pageHead(meta) + kpiRow([
        kpiHtml({ label: 'Fuel cost this month', key: 'cost', iconName: 'wallet', tone: 'warning', loading: true }),
        kpiHtml({ label: 'Litres this month', key: 'litres', iconName: 'fuel', tone: 'info', loading: true }),
        kpiHtml({ label: 'Average mileage', key: 'mileage', iconName: 'gauge', tone: 'success', loading: true }),
        kpiHtml({ label: 'Average price / litre', key: 'price', iconName: 'banknote', tone: 'neutral', loading: true }),
    ], 'data-summary') + `<div class="grid grid-2">
        ${chartCard('cost', 'Fuel cost by month', 'Total spent on fuel', { iconName: 'chart-column' })}
        ${chartCard('mileage', 'Mileage trend', 'Average km per litre across the fleet', { iconName: 'chart-line' })}
      </div>`;

    const page = crudPage(container, {
        canEdit: can('FINANCE_EDIT'),
        before,
        endpoint: '/api/fuel',
        singular: 'fuel record',
        plural: 'fuel records',
        emptyIcon: 'fuel',
        searchPlaceholder: 'Search station, notes, vehicle…',
        defaultSort: 'date,desc',
        filters: [
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'from', label: 'From', type: 'date' },
            { name: 'to', label: 'To', type: 'date' },
        ],
        columns: [
            { label: 'Date', sort: 'date', render: (f) => esc(fmtDate(f.fuelDate)) },
            { label: 'Vehicle', sort: 'vehicle', render: (f) => entityHtml({ title: esc(f.vehicle.registrationNumber), sub: esc(f.station || f.driver?.name || ''), iconName: 'fuel' }) },
            { label: 'Litres', sort: 'litres', className: 'num', render: (f) => fmtNumber(f.litres, 2) },
            { label: 'Cost', sort: 'cost', className: 'num', render: (f) => fmtMoney(f.totalCost) },
            { label: 'Price / L', className: 'num', render: (f) => fmtMoney(f.pricePerLitre) },
            { label: 'Odometer', sort: 'odometer', className: 'num', render: (f) => fmtKm(f.odometerKm) },
            { label: 'Mileage', className: 'num', render: (f) => (f.mileageKmPerLitre === null ? '<span class="muted">—</span>' : `<strong>${mileageText(f.mileageKmPerLitre)}</strong>`) },
        ],
        fields: async () => [
            { type: 'section', label: 'Fill-up' },
            { name: 'vehicleId', label: 'Vehicle', type: 'select', required: true, numeric: true, options: refs.vehicleOptions,
                onChange: (value, form) => {
                    const vehicle = refs.vehicles.find((v) => String(v.id) === value);
                    if (vehicle?.driverId && !form.elements.driverId.value) form.elements.driverId.value = vehicle.driverId;
                } },
            { name: 'driverId', label: 'Driver', type: 'select', numeric: true, options: refs.driverOptions, blankLabel: '— No driver —' },
            { name: 'fuelDate', label: 'Date', type: 'date', required: true },
            { name: 'odometerKm', label: 'Odometer (km)', type: 'number', required: true, min: 0, step: '0.1' },
            { name: 'litres', label: 'Litres', type: 'number', required: true, min: 0.01, step: '0.01' },
            { name: 'totalCost', label: 'Total cost', type: 'number', required: true, min: 0, step: '0.01' },
            { name: 'station', label: 'Fuel station', maxlength: 150 },
            { name: 'paymentMethod', label: 'Paid by', type: 'select', options: options(PAYMENT_METHODS) },
            { name: 'reference', label: 'Bill / reference no.', maxlength: 100 },
            { name: 'tripId', label: 'Trip', type: 'number', min: 1, step: 1, hint: 'Optional trip number (#). The bill then counts towards that trip’s profit.' },
            { name: 'fullTank', label: 'Filled to full tank', type: 'checkbox' },
            { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
        ],
        toForm: (f) => ({ ...f, vehicleId: f.vehicle.id, driverId: f.driver?.id ?? null }),
        defaults: () => ({ fuelDate: todayIso(), fullTank: true }),
        onChange: () => loadAnalytics(),
        view: (f, { edit, remove, canEdit }) => detailsDrawer({
            title: 'Fuel record',
            hero: { lead: `<span class="entity-icon lg">${icon('fuel')}</span>`, title: `${fmtLitres(f.litres)} · ${fmtMoney(f.totalCost)}`, sub: `${esc(vehicleLabel(f.vehicle))} · ${esc(fmtDate(f.fuelDate))}` },
            sections: [
                { title: 'Fill-up', rows: [
                    ['Vehicle', esc(vehicleLabel(f.vehicle))],
                    ['Driver', esc(f.driver?.name)],
                    ['Date', esc(fmtDate(f.fuelDate))],
                    ['Litres', fmtNumber(f.litres, 2)],
                    ['Total cost', fmtMoney(f.totalCost)],
                    ['Price per litre', fmtMoney(f.pricePerLitre)],
                    ['Full tank', f.fullTank ? 'Yes' : 'No'],
                    ['Station', esc(f.station)],
                ] },
                { title: 'Mileage', rows: [
                    ['Odometer', fmtKm(f.odometerKm)],
                    ['Distance since previous fill-up', f.distanceKm === null ? null : fmtKm(f.distanceKm)],
                    ['Mileage', esc(mileageText(f.mileageKmPerLitre))],
                ] },
                { title: 'Notes', rows: [['Notes', esc(f.notes)]] },
            ],
            actions: canEdit ? [
                { label: 'Edit', iconName: 'pencil', tone: 'primary', onClick: edit },
                { label: 'Delete', iconName: 'trash-2', tone: 'danger', onClick: remove },
            ] : [],
        }),
    });
    $('[data-crud]', container).insertAdjacentHTML('beforebegin', `<p class="hint">${icon('info', { size: 14 })} Mileage = distance since the vehicle's previous fill-up ÷ litres of this fill-up. Record every fill-up with its odometer reading for accurate figures.</p>`);

    const kpiRoot = $('[data-summary]', container);
    async function loadAnalytics() {
        try {
            const [mtd, months] = await Promise.all([monthToDate(), loadTrends()]);
            if (!alive) return;
            const c = mtd.cur.money;
            const p = mtd.prev.money;
            setKpi(kpiRoot, 'cost', fmtMoney(c.fuelCost, { compact: true }), deltaHtml(change(c.fuelCost, p.fuelCost)) || `${fmtNumber(c.fuelEntries)} fill-ups`);
            setKpi(kpiRoot, 'litres', fmtLitres(c.fuelLitres), deltaHtml(change(c.fuelLitres, p.fuelLitres)) || `${fmtNumber(c.fuelEntries)} fill-ups`);
            setKpi(kpiRoot, 'mileage', esc(mileageText(c.averageMileageKmPerLitre)),
                deltaHtml(change(c.averageMileageKmPerLitre, p.averageMileageKmPerLitre), { higherIsGood: true }) || 'Month to date');
            setKpi(kpiRoot, 'price', fmtMoney(c.averagePricePerLitre), deltaHtml(change(c.averagePricePerLitre, p.averagePricePerLitre)) || 'Month to date');

            charts.destroy();
            const labels = months.map((m) => monthLabel(m.month) + (m.partial ? '*' : ''));
            charts.add(barChart($('[data-chart="cost"]', container), {
                labels, series: [{ name: 'Fuel cost', values: months.map((m) => Number(m.fuelCost)), cls: 's4' }],
                format: (v) => fmtMoney(v), axisFormat: moneyCompact, empty: 'No fuel purchases recorded yet',
            }));
            const hasMileage = months.some((m) => m.averageMileageKmPerLitre !== null && Number(m.averageMileageKmPerLitre) > 0);
            charts.add(lineChart($('[data-chart="mileage"]', container), {
                labels,
                series: hasMileage ? [{ name: 'km / L', values: months.map((m) => (m.averageMileageKmPerLitre === null ? 0 : Number(m.averageMileageKmPerLitre))), cls: 's2' }] : [],
                format: (v) => `${fmtNumber(v, 2)} km/L`, axisFormat: (v) => fmtNumber(v, 1),
                empty: 'Monthly mileage needs at least two fill-ups of a vehicle in the same month',
            }));
        } catch (err) {
            kpiRoot.querySelectorAll('[data-value]').forEach((el) => { el.textContent = '—'; });
            kpiRoot.querySelectorAll('[data-sub]').forEach((el) => { el.textContent = err.message; });
        }
    }
    loadAnalytics();
    return () => {
        alive = false;
        page.destroy();
        charts.destroy();
    };
}
