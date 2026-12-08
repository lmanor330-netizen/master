import { crudPage, lookups } from '../crud.js';
import { badge, detailsDialog, esc, fmtDate, fmtMoney, label, options, todayIso, toast, vehicleLabel } from '../ui.js';

export const title = ['Expenses', 'Tolls, repairs, insurance, permits and other vehicle costs'];

const CATEGORIES = ['TOLL', 'PARKING', 'REPAIR', 'TYRES', 'INSURANCE', 'TAX', 'PERMIT', 'FINE', 'SALARY', 'LOADING', 'OTHER'];

export async function render(container) {
    let refs;
    try {
        refs = await lookups();
    } catch (err) {
        refs = { vehicleOptions: [] };
        toast(`Vehicle list unavailable: ${err.message}`, 'error');
    }
    const page = crudPage(container, {
        endpoint: '/api/expenses',
        singular: 'expense',
        plural: 'expenses',
        searchPlaceholder: 'Description, reference, vehicle…',
        filters: [
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'category', label: 'Category', options: options(CATEGORIES) },
            { name: 'from', label: 'From', type: 'date' },
            { name: 'to', label: 'To', type: 'date' },
        ],
        columns: [
            { label: 'Date', render: (e) => esc(fmtDate(e.expenseDate)) },
            { label: 'Vehicle', render: (e) => `<strong>${esc(e.vehicle.registrationNumber)}</strong>` },
            { label: 'Category', render: (e) => `<span class="status planned">${esc(label(e.category))}</span>` },
            { label: 'Amount', render: (e) => fmtMoney(e.amount), className: 'num' },
            { label: 'Description', render: (e) => esc(e.description || '—') },
            { label: 'Reference', render: (e) => esc(e.reference || '—') },
        ],
        fields: async () => [
            { name: 'vehicleId', label: 'Vehicle', type: 'select', required: true, numeric: true, options: refs.vehicleOptions },
            { name: 'category', label: 'Category', type: 'select', required: true, options: options(CATEGORIES) },
            { name: 'expenseDate', label: 'Date', type: 'date', required: true },
            { name: 'amount', label: 'Amount', type: 'number', required: true, min: 0.01, step: '0.01' },
            { name: 'reference', label: 'Reference / receipt no.', maxlength: 100 },
            { name: 'description', label: 'Description', full: true, maxlength: 300 },
        ],
        toForm: (e) => ({ ...e, vehicleId: e.vehicle.id }),
        defaults: () => ({ expenseDate: todayIso() }),
        view: (e) => detailsDialog(`Expense · ${label(e.category)}`, [
            ['Vehicle', esc(vehicleLabel(e.vehicle))],
            ['Date', esc(fmtDate(e.expenseDate))],
            ['Category', badge(e.category, 'planned')],
            ['Amount', fmtMoney(e.amount)],
            ['Description', esc(e.description)],
            ['Reference', esc(e.reference)],
        ]),
    });
    return () => page.destroy();
}
