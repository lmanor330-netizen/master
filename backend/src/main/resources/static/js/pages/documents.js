// Documents: RC, insurance, fitness, PUC, permits, road tax, licences and photos, with expiry reminders,
// renewal history and files stored on the server (PDF, JPEG, PNG, WebP up to 5 MB).
import { api, buildUrl } from '../api.js';
import { crudPage, emptyRefs, lookups } from '../crud.js';
import {
    $, badge, confirmDialog, detailsDrawer, entityHtml, esc, fmtDate, fmtNumber, formDialog, icon, kpiHtml, setKpi, toast,
} from '../ui.js';
import { kpiRow, pageHead } from './common.js';

export const DOC_TYPES = [
    { value: 'RC', label: 'Registration certificate (RC)', vehicle: true, driver: false, icon: 'file-badge' },
    { value: 'INSURANCE', label: 'Insurance', vehicle: true, driver: false, icon: 'shield-check' },
    { value: 'FITNESS', label: 'Fitness certificate', vehicle: true, driver: false, icon: 'circle-check' },
    { value: 'PUC', label: 'Pollution under control (PUC)', vehicle: true, driver: false, icon: 'activity' },
    { value: 'PERMIT', label: 'Permit', vehicle: true, driver: false, icon: 'scroll-text' },
    { value: 'ROAD_TAX', label: 'Road tax', vehicle: true, driver: false, icon: 'indian-rupee' },
    { value: 'LICENCE', label: 'Driving licence', vehicle: false, driver: true, icon: 'id-card' },
    { value: 'PHOTO', label: 'Photo', vehicle: true, driver: true, icon: 'image' },
    { value: 'OTHER', label: 'Other', vehicle: true, driver: true, icon: 'file-text' },
];
const typeOf = (v) => DOC_TYPES.find((t) => t.value === v) || DOC_TYPES[DOC_TYPES.length - 1];
export const ACCEPT = 'application/pdf,image/jpeg,image/png,image/webp';

export function expiryHtml(d) {
    if (!d.expiryDate) return '<span class="muted">No expiry</span>';
    const days = d.daysToExpiry;
    const sub = days < 0 ? `Expired ${fmtNumber(-days)} day${days === -1 ? '' : 's'} ago` : days === 0 ? 'Expires today' : `${fmtNumber(days)} day${days === 1 ? '' : 's'} left`;
    const tone = d.expiryState === 'EXPIRED' ? 'error' : d.expiryState === 'DUE_SOON' ? 'warning' : 'success';
    return `${esc(fmtDate(d.expiryDate))}<div class="entity-sub">${badge(d.expiryState, { tone, text: sub })}</div>`;
}

const fileSize = (b) => (b == null ? '' : b > 1048576 ? `${fmtNumber(b / 1048576, 1)} MB` : `${fmtNumber(Math.max(1, Math.round(b / 1024)))} KB`);

/** Download / view link for a document file (images open in a new tab, PDFs download). */
export function fileLink(d) {
    if (!d.hasFile) return '<span class="muted">No file</span>';
    const image = (d.contentType || '').startsWith('image/');
    const href = buildUrl(`/api/documents/${d.id}/file`, image ? { inline: true } : {});
    return `<a class="link" href="${esc(href)}" ${image ? 'target="_blank" rel="noopener"' : 'download'}>${icon(image ? 'image' : 'download')} ${esc(d.fileName)}</a> <span class="muted">${esc(fileSize(d.sizeBytes))}</span>`;
}

function formData(values, extra = {}) {
    const fd = new FormData();
    for (const [k, v] of Object.entries({ ...values, ...extra })) {
        if (v === null || v === undefined || v === '') continue;
        fd.append(k, v);
    }
    return fd;
}

/** Add-document dialog, also used from the vehicle and driver pages (owner fixed there). */
export function addDocumentDialog({ refs, owner, onDone }) {
    const forOwner = owner ? DOC_TYPES.filter((t) => (owner.kind === 'VEHICLE' ? t.vehicle : t.driver)) : DOC_TYPES;
    const fields = [
        { name: 'documentType', label: 'Document', type: 'select', required: true, options: forOwner.map((t) => ({ value: t.value, label: t.label })) },
        ...(owner ? [] : [
            { name: 'vehicleId', label: 'Vehicle', type: 'select', numeric: true, options: refs.vehicleOptions, blankLabel: '— Not for a vehicle —' },
            { name: 'driverId', label: 'Driver', type: 'select', numeric: true, options: refs.driverOptions, blankLabel: '— Not for a driver —', hint: 'Choose a vehicle or a driver.' },
        ]),
        { name: 'documentNumber', label: 'Number', maxlength: 80 },
        { name: 'issuer', label: 'Issued by', maxlength: 150, placeholder: 'RTO / insurer' },
        { name: 'issueDate', label: 'Issue date', type: 'date' },
        { name: 'expiryDate', label: 'Valid until', type: 'date', hint: 'Reminders appear 30 days before.' },
        { name: 'file', label: 'File (PDF, JPEG, PNG or WebP, up to 5 MB)', type: 'file', accept: ACCEPT, full: true },
        { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
    ];
    formDialog({
        title: owner ? `Add document · ${owner.label}` : 'Add document',
        fields,
        submitLabel: 'Add document',
        onSubmit: async (v) => {
            const extra = owner ? { [owner.kind === 'VEHICLE' ? 'vehicleId' : 'driverId']: owner.id } : {};
            await api('/api/documents', { method: 'POST', multipart: formData(v, extra) });
            toast('Document added', 'success');
            onDone?.();
        },
    });
}

export function renewDialog(d, onDone) {
    formDialog({
        title: `Renew ${typeOf(d.documentType).label.toLowerCase()} · ${d.owner?.label || ''}`,
        intro: `<p class="muted form-intro">The current document${d.documentNumber ? ` (${esc(d.documentNumber)})` : ''} is kept in the renewal history.</p>`,
        submitLabel: 'Save renewal',
        fields: [
            { name: 'documentNumber', label: 'New number', maxlength: 80, hint: 'Leave empty to keep the same number.' },
            { name: 'issuer', label: 'Issued by', maxlength: 150 },
            { name: 'issueDate', label: 'Issue date', type: 'date' },
            { name: 'expiryDate', label: 'Valid until', type: 'date', required: true },
            { name: 'file', label: 'New file', type: 'file', accept: ACCEPT, full: true },
            { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
        ],
        values: { issuer: d.issuer },
        onSubmit: async (v) => {
            await api(`/api/documents/${d.id}/renew`, { method: 'POST', multipart: formData(v) });
            toast('Document renewed', 'success');
            onDone?.();
        },
    });
}

export function documentDrawer(d, { canEdit, reload, edit, remove }) {
    const t = typeOf(d.documentType);
    detailsDrawer({
        title: 'Document',
        hero: { lead: `<span class="entity-icon lg">${icon(t.icon)}</span>`, title: esc(d.typeLabel), sub: esc(d.owner?.label || ''), badges: d.expiryDate ? badge(d.expiryState) : '' },
        sections: [
            { title: 'Details', rows: [
                ['For', d.owner ? `<a class="link" href="#/${d.owner.kind === 'VEHICLE' ? 'vehicle' : 'driver'}?id=${d.owner.id}">${esc(d.owner.label)}</a>` : null],
                ['Number', esc(d.documentNumber)],
                ['Issued by', esc(d.issuer)],
                ['Issue date', esc(fmtDate(d.issueDate))],
                ['Valid until', expiryHtml(d)],
                ['File', fileLink(d)],
                ['Notes', esc(d.notes)],
            ] },
            { title: 'Renewal history', rows: [['History', '<div data-history class="muted">Loading…</div>']] },
        ],
        actions: canEdit ? [
            ...(d.status === 'ACTIVE' ? [{ label: 'Renew', iconName: 'refresh-cw', tone: 'primary', onClick: () => renewDialog(d, reload) }] : []),
            { label: d.hasFile ? 'Replace file' : 'Upload file', iconName: 'upload', onClick: () => replaceFile(d, reload) },
            ...(edit ? [{ label: 'Edit', iconName: 'pencil', onClick: edit }] : []),
            ...(remove ? [{ label: 'Archive', iconName: 'archive', tone: 'danger', onClick: remove }] : []),
        ] : [],
    });
    api(`/api/documents/${d.id}/history`).then((list) => {
        const box = $('[data-history]');
        if (!box) return;
        box.innerHTML = list.length <= 1 ? 'No earlier versions.' : list.map((h) => `<div>${badge(h.status)} ${esc(h.documentNumber || '—')} · until ${esc(fmtDate(h.expiryDate))} ${h.hasFile ? fileLink(h) : ''}</div>`).join('');
    }).catch(() => {});
}

function replaceFile(d, reload) {
    formDialog({
        title: `${d.hasFile ? 'Replace' : 'Upload'} file · ${d.typeLabel}`,
        submitLabel: 'Upload',
        fields: [{ name: 'file', label: 'File (PDF, JPEG, PNG or WebP, up to 5 MB)', type: 'file', accept: ACCEPT, required: true, full: true }],
        onSubmit: async (v) => {
            await api(`/api/documents/${d.id}/file`, { method: 'POST', multipart: formData(v) });
            toast('File uploaded', 'success');
            reload?.();
        },
    });
}

export async function render(container, { meta, params }) {
    let refs;
    try {
        refs = await lookups();
    } catch (err) {
        refs = emptyRefs;
        toast(`Vehicle list unavailable: ${err.message}`, 'error');
    }
    const kpis = kpiRow([
        kpiHtml({ label: 'Expired', key: 'expired', iconName: 'octagon-alert', tone: 'error', loading: true, button: true }),
        kpiHtml({ label: 'Due in 30 days', key: 'soon', iconName: 'calendar-clock', tone: 'warning', loading: true, button: true }),
        kpiHtml({ label: 'Documents on file', key: 'total', iconName: 'folder-open', tone: 'info', loading: true, button: true }),
    ], 'data-summary');

    const page = crudPage(container, {
        before: pageHead(meta) + kpis,
        endpoint: '/api/documents',
        singular: 'document',
        plural: 'documents',
        emptyIcon: 'folder-open',
        searchPlaceholder: 'Search number, issuer, notes, file name…',
        filters: [
            { name: 'type', label: 'Type', options: DOC_TYPES.map((t) => ({ value: t.value, label: t.label })) },
            { name: 'expiry', label: 'Expiry', options: [{ value: 'EXPIRED', label: 'Expired' }, { value: 'DUE_SOON', label: 'Due in 30 days' }], initial: params.get('expiry') || '' },
            { name: 'vehicleId', label: 'Vehicle', options: refs.vehicleOptions },
            { name: 'driverId', label: 'Driver', options: refs.driverOptions },
        ],
        columns: [
            { label: 'Document', render: (d) => entityHtml({ title: esc(d.typeLabel), sub: esc(d.documentNumber || ''), iconName: typeOf(d.documentType).icon }) },
            { label: 'For', render: (d) => (d.owner ? `<strong>${esc(d.owner.label)}</strong><div class="entity-sub">${d.owner.kind === 'VEHICLE' ? 'Vehicle' : 'Driver'}</div>` : '—') },
            { label: 'Valid until', render: expiryHtml },
            { label: 'File', render: (d) => (d.hasFile ? `${icon((d.contentType || '').startsWith('image/') ? 'image' : 'file-text')} <span class="muted">${esc(fileSize(d.sizeBytes))}</span>` : '<span class="muted">—</span>') },
        ],
        onAdd: () => addDocumentDialog({ refs, onDone: () => { page.reload(); loadKpis(); } }),
        fields: async () => [
            { name: 'documentNumber', label: 'Number', maxlength: 80 },
            { name: 'issuer', label: 'Issued by', maxlength: 150 },
            { name: 'issueDate', label: 'Issue date', type: 'date' },
            { name: 'expiryDate', label: 'Valid until', type: 'date' },
            { name: 'notes', label: 'Notes', type: 'textarea', maxlength: 1000 },
        ],
        toForm: (d) => d,
        toRequest: (v, d) => ({ ...v, documentType: d.documentType, vehicleId: d.owner?.kind === 'VEHICLE' ? d.owner.id : null, driverId: d.owner?.kind === 'DRIVER' ? d.owner.id : null }),
        rowActions: (d) => (d.status === 'ACTIVE' && d.expiryDate && d.expiryState !== 'VALID' ? [{ label: 'Renew', iconName: 'refresh-cw', onClick: (item, reload) => renewDialog(item, () => { reload(); loadKpis(); }) }] : []),
        onDelete: async (d, reload) => {
            if (!(await confirmDialog(`Archive this ${d.typeLabel.toLowerCase()}? It is hidden from the list and reminders; the file is kept.`, 'Archive', { title: 'Archive document' }))) return;
            try {
                await api(`/api/documents/${d.id}`, { method: 'DELETE' });
                toast('Document archived', 'success');
                reload();
                loadKpis();
            } catch (err) {
                toast(err.message, 'error');
            }
        },
        onChange: () => loadKpis(),
        view: (d, ctx) => documentDrawer(d, ctx),
    });

    const kpiRoot = $('[data-summary]', container);
    async function loadKpis() {
        try {
            const [expired, soon, all] = await Promise.all([
                api('/api/documents', { query: { expiry: 'EXPIRED', size: 1 } }),
                api('/api/documents', { query: { expiry: 'DUE_SOON', size: 1 } }),
                api('/api/documents', { query: { size: 1 } }),
            ]);
            setKpi(kpiRoot, 'expired', fmtNumber(expired.total), expired.total ? 'Renew these now' : 'Nothing expired');
            setKpi(kpiRoot, 'soon', fmtNumber(soon.total), 'Renew before they lapse');
            setKpi(kpiRoot, 'total', fmtNumber(all.total), 'Active documents');
        } catch {
            kpiRoot.querySelectorAll('[data-value]').forEach((el) => { el.textContent = '—'; });
        }
    }
    kpiRoot.addEventListener('click', (e) => {
        const k = e.target.closest('[data-kpi]')?.dataset.kpi;
        if (k) page.setFilters({ expiry: k === 'expired' ? 'EXPIRED' : k === 'soon' ? 'DUE_SOON' : '' });
    });
    loadKpis();
    return () => page.destroy();
}
