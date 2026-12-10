import { barChart, donutChart, legendHtml, monthLabel } from '../charts.js';
import { can, crudPage, emptyRefs, lookups } from '../crud.js';
import {
    $, cardHtml, change, deltaHtml, detailsDrawer, entityHtml, esc, fmtDate, fmtMoney, icon, kpiHtml, label, options, setKpi, todayIso, toast,
    vehicleLabel,
} from '../ui.js';
import { PAYMENT_METHODS, chartCard, chartSet, kpiRow, loadTrends, monthToDate, moneyCompact, pageHead } from './common.js';

// Fuel goes under Fuel and workshop bills under Maintenance, so no cost is counted twice.
const CATEGORIES = ['TOLL', 'PARKING', 'REPAIR', 'TYRES', 'INSURANCE', 'TAX', 'PERMIT', 'FINE', 'SALARY', 'LOADING',
    'DRIVER_ADVANCE', 'ALLOWANCE', 'FOOD', 'ACCOMMODATION', 'OTHER'];
const CATEGORY_ICONS = { TOLL: 'milestone', PARKING: 'circle-stop', REPAIR: 'wrench', TYRES: 'circle-stop', INSURANCE: 'shield-check', TAX: 'file-text',
    PERMIT: 'clipboard-list', FINE: 'triangle-alert', SALARY: 'users', LOADING: 'package', OTHER: 'receipt' };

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
        kpiHtml({ label: 'Expenses this month', key: 'total', iconName: 'receipt', tone: 'warning', loading: true }),
        kpiHtml({ label: 'Top category', key: 'top', iconName: 'chart-pie', tone: 'violet', loading: true }),
        kpiHtml({ label: 'Maintenance this month', key: 'maint', iconName: 'wrench', tone: 'info', loading: true }),
        kpiHtml({ label: 'Operating cost this month', key: 'opex', iconName: 'wallet', tone: 'neutral', loading: true }),
    ], 'data-summary') + `<div class="grid grid-side-main">
        ${cardHtml({ title: 'This month by category', iconName: 'chart-pie', body: '<div class="donut-wrap"><div class="chart" data-chart="category"></div><div data-legend></div></div>' })}
        ${chartCard('trend', 'Monthly expense trend', 'Expenses and maintenance', { iconName: 'chart-column', footer: '<div data-trend-legend></div>' })}
      </div>`;

    const page = crudPage(container, {
        canEdit: can('FINANCE_EDIT'),
        before,
        endpoint: '/api/expenses',
        singular: 'expense',
        plural: 'expenses',
        emptyIcon: 'receipt',
        searchPlaceholder: 'Search description, reference, vehicle…',
        defaultSort: 'date,desc',
        filters: [
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'category', label: 'Category', options: options(CATEGORIES) },
            { name: 'from', label: 'From', type: 'date' },
            { name: 'to', label: 'To', type: 'date' },
        ],
        columns: [
            { label: 'Date', sort: 'date', render: (e) => esc(fmtDate(e.expenseDate)) },
            { label: 'Category', sort: 'category', render: (e) => entityHtml({ title: esc(label(e.category)), sub: esc(e.reference || ''), iconName: CATEGORY_ICONS[e.category] || 'receipt' }) },
            { label: 'Vehicle', sort: 'vehicle', render: (e) => `<strong>${esc(e.vehicle.registrationNumber)}</strong>${e.vehicle.name ? `<div class="entity-sub">${esc(e.vehicle.name)}</div>` : ''}` },
            { label: 'Description', render: (e) => `<span class="truncate">${esc(e.description || '—')}</span>` },
            { label: 'Amount', sort: 'amount', className: 'num', render: (e) => `<strong>${fmtMoney(e.amount)}</strong>` },
        ],
        fields: async () => [
            { name: 'vehicleId', label: 'Vehicle', type: 'select', required: true, numeric: true, options: refs.vehicleOptions },
            { name: 'category', label: 'Category', type: 'select', required: true, options: options(CATEGORIES) },
            { name: 'expenseDate', label: 'Date', type: 'date', required: true },
            { name: 'amount', label: 'Amount', type: 'number', required: true, min: 0.01, step: '0.01' },
            { name: 'paymentMethod', label: 'Paid by', type: 'select', options: options(PAYMENT_METHODS) },
            { name: 'reference', label: 'Reference / receipt no.', maxlength: 100 },
            { name: 'driverId', label: 'Driver', type: 'select', numeric: true, options: refs.driverOptions, blankLabel: '— No driver —', hint: 'For advances and allowances paid to a driver.' },
            { name: 'tripId', label: 'Trip', type: 'number', min: 1, step: 1, hint: 'Optional trip number (#) this cost belongs to.' },
            { name: 'description', label: 'Description', full: true, maxlength: 300 },
        ],
        toForm: (e) => ({ ...e, vehicleId: e.vehicle.id, driverId: e.driver?.id ?? null }),
        defaults: () => ({ expenseDate: todayIso() }),
        onChange: () => loadAnalytics(),
        view: (e, { edit, remove, canEdit }) => detailsDrawer({
            title: 'Expense',
            hero: { lead: `<span class="entity-icon lg">${icon(CATEGORY_ICONS[e.category] || 'receipt')}</span>`, title: fmtMoney(e.amount), sub: `${esc(label(e.category))} · ${esc(fmtDate(e.expenseDate))}` },
            sections: [{ rows: [
                ['Vehicle', esc(vehicleLabel(e.vehicle))],
                ['Date', esc(fmtDate(e.expenseDate))],
                ['Category', esc(label(e.category))],
                ['Amount', fmtMoney(e.amount)],
                ['Description', esc(e.description)],
                ['Reference', esc(e.reference)],
            ] }],
            actions: canEdit ? [
                { label: 'Edit', iconName: 'pencil', tone: 'primary', onClick: edit },
                { label: 'Delete', iconName: 'trash-2', tone: 'danger', onClick: remove },
            ] : [],
        }),
    });

    const kpiRoot = $('[data-summary]', container);
    async function loadAnalytics() {
        try {
            const [mtd, months] = await Promise.all([monthToDate(), loadTrends()]);
            if (!alive) return;
            const c = mtd.cur.money;
            const p = mtd.prev.money;
            const cats = Object.entries(mtd.cur.categories || {}).map(([k, v]) => [k, Number(v)]).filter(([, v]) => v > 0).sort((a, b) => b[1] - a[1]);
            setKpi(kpiRoot, 'total', fmtMoney(c.expenseCost, { compact: true }), deltaHtml(change(c.expenseCost, p.expenseCost)) || 'Month to date');
            setKpi(kpiRoot, 'top', cats.length ? esc(label(cats[0][0])) : '—',
                cats.length ? `${fmtMoney(cats[0][1])} · ${Math.round((cats[0][1] / Number(c.expenseCost || 1)) * 100)}% of expenses` : 'No expenses this month');
            setKpi(kpiRoot, 'maint', fmtMoney(c.maintenanceCost, { compact: true }), deltaHtml(change(c.maintenanceCost, p.maintenanceCost)) || 'Month to date');
            setKpi(kpiRoot, 'opex', fmtMoney(c.totalCost, { compact: true }), deltaHtml(change(c.totalCost, p.totalCost)) || 'Fuel + expenses + maintenance');

            charts.destroy();
            const segments = cats.slice(0, 6).map(([k, v], i) => ({ label: label(k), value: v, cls: `s${i + 1}` }));
            const rest = cats.slice(6).reduce((s, [, v]) => s + v, 0);
            if (rest > 0) segments.push({ label: 'Other categories', value: rest, cls: 's7' });
            charts.add(donutChart($('[data-chart="category"]', container), {
                segments, center: fmtMoney(c.expenseCost, { compact: true }), sub: 'this month', format: (v) => fmtMoney(v),
                empty: 'No expenses recorded this month',
            }));
            $('[data-legend]', container).innerHTML = segments.length ? legendHtml(segments.map((s) => ({ ...s, value: fmtMoney(s.value) })), 'donut-legend') : '';
            charts.add(barChart($('[data-chart="trend"]', container), {
                labels: months.map((m) => monthLabel(m.month) + (m.partial ? '*' : '')), stacked: true,
                series: [
                    { name: 'Expenses', values: months.map((m) => Number(m.expenseCost)), cls: 's1' },
                    { name: 'Maintenance', values: months.map((m) => Number(m.maintenanceCost)), cls: 's5' },
                ],
                format: (v) => fmtMoney(v), axisFormat: moneyCompact, empty: 'No expenses or maintenance costs recorded yet',
            }));
            $('[data-trend-legend]', container).innerHTML = `${legendHtml([{ label: 'Expenses', cls: 's1' }, { label: 'Maintenance', cls: 's5' }])}<span class="hint">* month to date</span>`;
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
