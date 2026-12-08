import { crudPage, lookups } from '../crud.js';
import { detailsDialog, esc, fmtDate, fmtKm, fmtMoney, fmtNumber, todayIso, toast, vehicleLabel } from '../ui.js';

export const title = ['Fuel Management', 'Fuel purchases, odometer readings and mileage'];

export async function render(container) {
    let refs;
    try {
        refs = await lookups();
    } catch (err) {
        refs = { vehicles: [], drivers: [], vehicleOptions: [], driverOptions: [] };
        toast(`Vehicle list unavailable: ${err.message}`, 'error');
    }
    const mileage = (f) => (f.mileageKmPerLitre === null ? '<span class="muted">—</span>' : `${fmtNumber(f.mileageKmPerLitre, 2)} km/L`);

    const page = crudPage(container, {
        endpoint: '/api/fuel',
        singular: 'fuel record',
        plural: 'fuel records',
        searchPlaceholder: 'Station, notes, vehicle…',
        filters: [
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'from', label: 'From', type: 'date' },
            { name: 'to', label: 'To', type: 'date' },
        ],
        columns: [
            { label: 'Date', render: (f) => esc(fmtDate(f.fuelDate)) },
            { label: 'Vehicle', render: (f) => `<strong>${esc(f.vehicle.registrationNumber)}</strong>` },
            { label: 'Litres', render: (f) => fmtNumber(f.litres, 2), className: 'num' },
            { label: 'Cost', render: (f) => fmtMoney(f.totalCost), className: 'num' },
            { label: 'Price / L', render: (f) => fmtMoney(f.pricePerLitre), className: 'num' },
            { label: 'Odometer', render: (f) => fmtKm(f.odometerKm), className: 'num' },
            { label: 'Mileage', render: mileage, className: 'num' },
        ],
        fields: async () => [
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
            { name: 'fullTank', label: 'Filled to full tank', type: 'checkbox', hint: '' },
            { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
        ],
        toForm: (f) => ({ ...f, vehicleId: f.vehicle.id, driverId: f.driver?.id ?? null }),
        defaults: () => ({ fuelDate: todayIso(), fullTank: true }),
        view: (f) => detailsDialog(`Fuel · ${f.vehicle.registrationNumber}`, [
            ['Vehicle', esc(vehicleLabel(f.vehicle))],
            ['Driver', esc(f.driver?.name)],
            ['Date', esc(fmtDate(f.fuelDate))],
            ['Litres', fmtNumber(f.litres, 2)],
            ['Total cost', fmtMoney(f.totalCost)],
            ['Price per litre', fmtMoney(f.pricePerLitre)],
            ['Odometer', fmtKm(f.odometerKm)],
            ['Distance since previous fill-up', f.distanceKm === null ? null : fmtKm(f.distanceKm)],
            ['Mileage', mileage(f)],
            ['Full tank', f.fullTank ? 'Yes' : 'No'],
            ['Station', esc(f.station)],
            ['Notes', esc(f.notes)],
        ]),
        before: '<div class="alert info">Mileage is estimated from the distance since the previous fill-up of the same vehicle divided by the litres of this fill-up. Record every fill-up with its odometer reading for accurate figures.</div>',
    });
    return () => page.destroy();
}
