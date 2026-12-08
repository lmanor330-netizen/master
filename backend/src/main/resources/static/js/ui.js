// Shared UI helpers. Every value inserted as HTML goes through esc() to prevent XSS.

export const state = {
    user: null,
    config: { currency: 'INR', demoMode: false, traccarConfigured: false },
};

export function esc(value) {
    if (value === null || value === undefined) return '';
    return String(value)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

export const $ = (selector, root = document) => root.querySelector(selector);
export const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

// ---- Formatting -------------------------------------------------------------------------------

const DASH = '—';

export function fmtNumber(value, digits = 0) {
    if (value === null || value === undefined || value === '') return DASH;
    return Number(value).toLocaleString(undefined, { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

export function fmtMoney(value) {
    if (value === null || value === undefined || value === '') return DASH;
    try {
        return Number(value).toLocaleString(undefined, { style: 'currency', currency: state.config.currency || 'INR' });
    } catch {
        return fmtNumber(value, 2);
    }
}

export const fmtKm = (value) => (value === null || value === undefined ? DASH : `${fmtNumber(value, Number(value) % 1 ? 1 : 0)} km`);

export function fmtDate(isoDate) {
    if (!isoDate) return DASH;
    const [y, m, d] = isoDate.split('-').map(Number);
    return new Date(y, m - 1, d).toLocaleDateString(undefined, { day: '2-digit', month: 'short', year: 'numeric' });
}

export function fmtDateTime(iso) {
    if (!iso) return DASH;
    return new Date(iso).toLocaleString(undefined, { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' });
}

export function fmtAgo(iso) {
    if (!iso) return DASH;
    const seconds = Math.round((Date.now() - new Date(iso).getTime()) / 1000);
    if (seconds < 60) return 'just now';
    if (seconds < 3600) return `${Math.floor(seconds / 60)} min ago`;
    if (seconds < 86400) return `${Math.floor(seconds / 3600)} h ago`;
    return fmtDateTime(iso);
}

/** IN_PROGRESS -> "In progress" */
export function label(value) {
    if (!value) return DASH;
    const text = String(value).replace(/_/g, ' ').toLowerCase();
    return text.charAt(0).toUpperCase() + text.slice(1);
}

const STATUS_LABELS = { NO_GPS: 'No GPS' };

export function badge(value, extraClass = '') {
    if (!value) return DASH;
    const cls = String(value).toLowerCase().replace(/[^a-z_]/g, '');
    return `<span class="status ${cls} ${esc(extraClass)}">${esc(STATUS_LABELS[value] || label(value))}</span>`;
}

export function todayIso() {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

export function monthStartIso() {
    return todayIso().slice(0, 8) + '01';
}

/** ISO instant -> value for <input type="datetime-local"> in the browser's time zone. */
export function toLocalInput(iso) {
    if (!iso) return '';
    const d = new Date(iso);
    const pad = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function vehicleLabel(ref) {
    if (!ref) return DASH;
    return ref.name ? `${ref.registrationNumber} (${ref.name})` : ref.registrationNumber;
}

export function debounce(fn, ms = 300) {
    let timer;
    return (...args) => {
        clearTimeout(timer);
        timer = setTimeout(() => fn(...args), ms);
    };
}

// ---- States -----------------------------------------------------------------------------------

export function loadingHtml(message = 'Loading…') {
    return `<div class="state"><div class="spinner" aria-hidden="true"></div>${esc(message)}</div>`;
}

export function emptyHtml(message, icon = '📭') {
    return `<div class="state empty"><span class="icon" aria-hidden="true">${icon}</span>${esc(message)}</div>`;
}

export function errorHtml(message) {
    return `<div class="state error" role="alert"><strong>Could not load data.</strong><br>${esc(message)}
        <br><br><button type="button" class="btn small" data-retry>Try again</button></div>`;
}

/** Full-width table cell variants of the states above. */
export const rowState = (cols, html) => `<tr><td colspan="${cols}">${html}</td></tr>`;

// ---- Toasts -----------------------------------------------------------------------------------

export function toast(message, type = 'info') {
    const el = document.createElement('div');
    el.className = `toast ${type}`;
    el.textContent = message;
    $('#toasts').appendChild(el);
    setTimeout(() => el.remove(), type === 'error' ? 7000 : 3500);
}

// ---- Modal ------------------------------------------------------------------------------------

const modal = () => $('#modal');

export function openModal(title, html) {
    $('#modal-title').textContent = title;
    $('#modal-body').innerHTML = html;
    if (!modal().open) modal().showModal();
    return $('#modal-body');
}

export function closeModal() {
    if (modal().open) modal().close();
    $('#modal-body').innerHTML = '';
}

export function initModal() {
    $('#modal-close').addEventListener('click', closeModal);
    modal().addEventListener('click', (e) => {
        if (e.target === modal()) closeModal(); // click on backdrop
    });
}

export function confirmDialog(message, confirmLabel = 'Delete') {
    return new Promise((resolve) => {
        const body = openModal('Please confirm', `<p>${esc(message)}</p>
            <div class="form-actions">
              <button type="button" class="btn" data-no>Cancel</button>
              <button type="button" class="btn danger" data-yes>${esc(confirmLabel)}</button>
            </div>`);
        const done = (value) => {
            modal().removeEventListener('close', onClose);
            closeModal();
            resolve(value);
        };
        const onClose = () => resolve(false);
        modal().addEventListener('close', onClose, { once: true });
        $('[data-no]', body).addEventListener('click', () => done(false));
        $('[data-yes]', body).addEventListener('click', () => done(true));
    });
}

export function detailsDialog(title, rows) {
    const items = rows
        .filter(([, value]) => value !== undefined)
        .map(([name, value]) => `<dt>${esc(name)}</dt><dd>${value === null || value === '' ? DASH : value}</dd>`)
        .join('');
    openModal(title, `<dl class="details">${items}</dl>`);
}

// ---- Forms ------------------------------------------------------------------------------------

/**
 * Field spec: { name, label, type, required, options:[{value,label}], step, min, max, full, hint,
 *               placeholder, numeric (select value as number), onChange(value, form) }
 * Types: text, email, tel, number, date, datetime, select, textarea, checkbox, password.
 */
function fieldHtml(f, value) {
    const req = f.required ? ' required' : '';
    const star = f.required ? ' <span class="req">*</span>' : '';
    const attrs = `name="${esc(f.name)}"${req}${f.placeholder ? ` placeholder="${esc(f.placeholder)}"` : ''}`
        + `${f.maxlength ? ` maxlength="${f.maxlength}"` : ''}${f.autocomplete ? ` autocomplete="${esc(f.autocomplete)}"` : ''}`;
    const hint = f.hint ? `<span class="hint">${esc(f.hint)}</span>` : '';
    const cls = f.type === 'checkbox' ? 'check' : f.full || f.type === 'textarea' ? 'full' : '';
    let input;
    switch (f.type) {
        case 'select': {
            const opts = (f.options || []).map((o) =>
                `<option value="${esc(o.value)}"${String(o.value) === String(value ?? '') ? ' selected' : ''}>${esc(o.label)}</option>`).join('');
            const blank = f.required && value !== null && value !== undefined && value !== '' ? '' : `<option value="">${esc(f.blankLabel || '— Select —')}</option>`;
            input = `<select ${attrs}>${blank}${opts}</select>`;
            break;
        }
        case 'textarea':
            input = `<textarea ${attrs}>${esc(value ?? '')}</textarea>`;
            break;
        case 'checkbox':
            return `<label class="${cls}"><input type="checkbox" name="${esc(f.name)}"${value ? ' checked' : ''}> ${esc(f.label)}${hint}</label>`;
        case 'datetime':
            input = `<input type="datetime-local" ${attrs} value="${esc(toLocalInput(value))}">`;
            break;
        case 'number':
            input = `<input type="number" ${attrs} value="${esc(value ?? '')}" step="${esc(f.step ?? 'any')}"${f.min !== undefined ? ` min="${f.min}"` : ''}${f.max !== undefined ? ` max="${f.max}"` : ''}>`;
            break;
        default:
            input = `<input type="${esc(f.type || 'text')}" ${attrs} value="${esc(value ?? '')}">`;
    }
    return `<label class="${cls}">${esc(f.label)}${star}${input}${hint}</label>`;
}

function readForm(form, fields) {
    const values = {};
    for (const f of fields) {
        const el = form.elements[f.name];
        if (!el) continue;
        if (f.type === 'checkbox') {
            values[f.name] = el.checked;
            continue;
        }
        const raw = el.value.trim();
        if (raw === '') {
            values[f.name] = null;
        } else if (f.type === 'number' || f.numeric) {
            values[f.name] = Number(raw);
        } else if (f.type === 'datetime') {
            values[f.name] = new Date(raw).toISOString();
        } else {
            values[f.name] = raw;
        }
    }
    return values;
}

/**
 * Opens a modal form. onSubmit(values) may return a promise; errors are shown inside the form and
 * the dialog stays open. Resolves after a successful submit.
 */
export function formDialog({ title, fields, values = {}, submitLabel = 'Save', onSubmit, intro = '' }) {
    const body = openModal(title, `<form novalidate>
        ${intro}
        <div class="form-grid">${fields.map((f) => fieldHtml(f, values[f.name])).join('')}</div>
        <div class="alert error" role="alert" hidden data-error></div>
        <div class="form-actions">
          <button type="button" class="btn" data-cancel>Cancel</button>
          <button type="submit" class="btn primary">${esc(submitLabel)}</button>
        </div>
      </form>`);
    const form = $('form', body);
    const errorBox = $('[data-error]', form);
    $('[data-cancel]', form).addEventListener('click', closeModal);
    for (const f of fields) {
        if (f.onChange && form.elements[f.name]) {
            form.elements[f.name].addEventListener('change', (e) => f.onChange(e.target.value, form));
        }
    }
    const first = form.querySelector('input:not([type=checkbox]), select, textarea');
    if (first) first.focus();

    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        errorBox.hidden = true;
        if (!form.checkValidity()) {
            const invalid = form.querySelector(':invalid');
            errorBox.textContent = `Please check “${invalid?.closest('label')?.firstChild?.textContent?.trim() || 'the highlighted field'}”: ${invalid?.validationMessage || 'invalid value'}`;
            errorBox.hidden = false;
            invalid?.focus();
            return;
        }
        const button = form.querySelector('button[type=submit]');
        button.disabled = true;
        try {
            await onSubmit(readForm(form, fields), form);
            closeModal();
        } catch (err) {
            errorBox.textContent = err.message || 'Saving failed.';
            errorBox.hidden = false;
        } finally {
            button.disabled = false;
        }
    });
    return form;
}

export const options = (values) => values.map((v) => ({ value: v, label: label(v) }));
