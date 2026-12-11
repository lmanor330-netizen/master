// Shared UI building blocks. Every value inserted as HTML goes through esc() to prevent XSS.
import { APP, STATUS_LABELS, STATUS_TONES } from './config.js';
import { icon } from './icons.js';

export { icon };

export const state = {
    user: null,
    config: { currency: 'INR', demoMode: false, traccarConfigured: false, companyName: null, accentColor: null },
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

export const DASH = '—';
const isBlank = (v) => v === null || v === undefined || v === '';

export function fmtNumber(value, digits = 0) {
    if (isBlank(value)) return DASH;
    return Number(value).toLocaleString(APP.locale, { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

export function fmtMoney(value, { compact = false } = {}) {
    if (isBlank(value)) return DASH;
    try {
        return Number(value).toLocaleString(APP.locale, {
            style: 'currency', currency: state.config.currency || 'INR',
            ...(compact ? { notation: 'compact', maximumFractionDigits: 1 } : {}),
        });
    } catch {
        return fmtNumber(value, 2);
    }
}

export const fmtKm = (value) => (isBlank(value) ? DASH : `${fmtNumber(value, Number(value) % 1 ? 1 : 0)} km`);
export const fmtLitres = (value) => (isBlank(value) ? DASH : `${fmtNumber(value, 1)} L`);
export const fmtPercent = (value, digits = 0) => (isBlank(value) ? DASH : `${fmtNumber(value, digits)}%`);

export function fmtDate(isoDate) {
    if (!isoDate) return DASH;
    const [y, m, d] = isoDate.split('-').map(Number);
    return new Date(y, m - 1, d).toLocaleDateString(APP.locale, { day: '2-digit', month: 'short', year: 'numeric' });
}

export function fmtDateTime(iso) {
    if (!iso) return DASH;
    return new Date(iso).toLocaleString(APP.locale, { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' });
}

export function fmtAgo(iso) {
    if (!iso) return DASH;
    const seconds = Math.round((Date.now() - new Date(iso).getTime()) / 1000);
    if (seconds < 60) return 'just now';
    if (seconds < 3600) return `${Math.floor(seconds / 60)} min ago`;
    if (seconds < 86400) return `${Math.floor(seconds / 3600)} h ago`;
    if (seconds < 7 * 86400) return `${Math.floor(seconds / 86400)} d ago`;
    return fmtDate(new Date(iso).toISOString().slice(0, 10));
}

export function fmtDuration(startIso, endIso) {
    if (!startIso || !endIso) return DASH;
    const minutes = Math.round((new Date(endIso) - new Date(startIso)) / 60000);
    if (!(minutes >= 0)) return DASH;
    if (minutes < 60) return `${minutes} min`;
    const h = Math.floor(minutes / 60);
    if (h < 48) return `${h} h ${minutes % 60 ? `${minutes % 60} min` : ''}`.trim();
    return `${Math.floor(h / 24)} d ${h % 24} h`;
}

/** IN_PROGRESS -> "In progress" */
export function label(value) {
    if (!value) return DASH;
    if (STATUS_LABELS[value]) return STATUS_LABELS[value];
    const text = String(value).replace(/_/g, ' ').toLowerCase();
    return text.charAt(0).toUpperCase() + text.slice(1);
}

export function badge(value, { tone, text } = {}) {
    if (!value) return DASH;
    const cls = tone ?? STATUS_TONES[value] ?? '';
    return `<span class="badge ${esc(cls)}">${esc(text || label(value))}</span>`;
}

export const demoBadge = () => '<span class="badge demo" title="Simulated, not real GPS data">DEMO</span>';

export function todayIso() {
    const d = new Date();
    return isoDate(d);
}

export function isoDate(d) {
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
    return ref.name ? `${ref.registrationNumber} · ${ref.name}` : ref.registrationNumber;
}

export function debounce(fn, ms = 300) {
    let timer;
    return (...args) => {
        clearTimeout(timer);
        timer = setTimeout(() => fn(...args), ms);
    };
}

/** Percentage change (null when there is no comparable base). */
export function change(current, previous) {
    const c = Number(current) || 0;
    const p = Number(previous) || 0;
    if (p === 0) return null;
    return ((c - p) / p) * 100;
}

/**
 * Change indicator. `higherIsGood` flips the colours (e.g. distance up = green; cost up = red).
 */
export function deltaHtml(pct, { higherIsGood = false, suffix = 'vs same period last month' } = {}) {
    if (pct === null || pct === undefined || !Number.isFinite(pct)) return '';
    const rounded = Math.round(pct);
    if (rounded === 0) return `<span class="delta flat">0%</span><span>${esc(suffix)}</span>`;
    const dir = rounded > 0 ? 'up' : 'down';
    return `<span class="delta ${dir}${higherIsGood ? ' good' : ''}">${icon(dir === 'up' ? 'arrow-up' : 'arrow-down', { size: 12 })}${Math.abs(rounded)}%</span><span>${esc(suffix)}</span>`;
}

// ---- Building blocks --------------------------------------------------------------------------

const AVATAR_COLOURS = 8;
export function initials(name) {
    const parts = String(name || '?').trim().split(/\s+/);
    return ((parts[0]?.[0] || '') + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase() || '?';
}
export function avatarHtml(name, size = '') {
    let hash = 0;
    for (const ch of String(name || '')) hash = (hash * 31 + ch.charCodeAt(0)) >>> 0;
    return `<span class="avatar c${(hash % AVATAR_COLOURS) + 1} ${size}" aria-hidden="true">${esc(initials(name))}</span>`;
}

/** Entity cell: icon or avatar + title + subtitle. */
export function entityHtml({ title, sub, iconName, avatar }) {
    const lead = avatar ? avatarHtml(avatar) : `<span class="entity-icon">${icon(iconName || 'truck')}</span>`;
    return `<div class="entity">${lead}<div class="entity-text"><span class="entity-title">${title}</span>${sub ? `<span class="entity-sub">${sub}</span>` : ''}</div></div>`;
}

/**
 * KPI card. { label, value (html), sub (html), iconName, tone: success|warning|error|info|neutral|violet,
 *  key (data-kpi), href, button }
 */
export function kpiHtml({ label: text, value = '', sub = '', iconName = 'activity', tone = '', key = '', href = '', button = false, loading = false }) {
    const tag = href ? 'a' : button ? 'button' : 'div';
    const attrs = `${href ? ` href="${esc(href)}"` : ''}${button ? ' type="button"' : ''}${key ? ` data-kpi="${esc(key)}"` : ''}`;
    return `<${tag} class="kpi ${tone ? `tone-${tone}` : ''}"${attrs}>
        <div class="kpi-head"><span class="kpi-label">${esc(text)}</span><span class="kpi-icon">${icon(iconName)}</span></div>
        <div class="kpi-value" data-value>${loading ? '<span class="skeleton value"></span>' : value}</div>
        <div class="kpi-sub" data-sub>${loading ? '<span class="skeleton text"></span>' : sub}</div>
      </${tag}>`;
}

/** Updates a KPI rendered with kpiHtml({ key }). */
export function setKpi(root, key, value, sub) {
    const el = root.querySelector(`[data-kpi="${key}"]`);
    if (!el) return;
    if (value !== undefined) el.querySelector('[data-value]').innerHTML = value;
    if (sub !== undefined) el.querySelector('[data-sub]').innerHTML = sub;
}

export function cardHtml({ title, subtitle = '', iconName = '', actions = '', body = '', bodyClass = '', footer = '', attrs = '' }) {
    return `<section class="card" ${attrs}>
        <div class="card-header"><div><h2 class="card-title">${iconName ? icon(iconName) : ''}${esc(title)}</h2>${subtitle ? `<p class="card-subtitle">${subtitle}</p>` : ''}</div>${actions}</div>
        <div class="card-body ${bodyClass}">${body}</div>
        ${footer ? `<div class="card-footer">${footer}</div>` : ''}
      </section>`;
}

// ---- States -----------------------------------------------------------------------------------

export function loadingHtml(message = 'Loading…') {
    return `<div class="state compact" role="status"><div class="spinner" aria-hidden="true"></div><p>${esc(message)}</p></div>`;
}

export function skeletonRows(cols, rows = 5) {
    return Array.from({ length: rows }, () => `<tr class="skeleton-rows">${Array.from({ length: cols }, (_, i) =>
        `<td><span class="skeleton ${i === 0 ? '' : 'text'}"></span></td>`).join('')}</tr>`).join('');
}

/** Empty state. opts: { title, iconName, action: html } */
export function emptyHtml(message, { title = '', iconName = 'package', action = '' } = {}) {
    return `<div class="state"><span class="state-icon">${icon(iconName)}</span>${title ? `<h3>${esc(title)}</h3>` : ''}<p>${esc(message)}</p>${action}</div>`;
}

export function errorHtml(message) {
    return `<div class="state error" role="alert"><span class="state-icon">${icon('triangle-alert')}</span><h3>Could not load data</h3>
        <p>${esc(message)}</p><button type="button" class="btn btn-sm" data-retry>${icon('refresh-cw')}Try again</button></div>`;
}

/** Full-width table cell variants of the states above. */
export const rowState = (cols, html) => `<tr><td colspan="${cols}">${html}</td></tr>`;

export function alertHtml(tone, html, iconName) {
    const icons = { info: 'info', success: 'circle-check', warning: 'triangle-alert', error: 'circle-x' };
    return `<div class="alert ${tone}" role="${tone === 'error' ? 'alert' : 'status'}">${icon(iconName || icons[tone] || 'info')}<div>${html}</div></div>`;
}

// ---- Toasts -----------------------------------------------------------------------------------

export function toast(message, type = 'info') {
    const tone = type === 'ok' ? 'success' : type;
    const el = document.createElement('div');
    el.className = `toast ${tone}`;
    el.setAttribute('role', tone === 'error' ? 'alert' : 'status');
    el.innerHTML = `${icon(tone === 'success' ? 'circle-check' : tone === 'error' ? 'circle-x' : 'info')}<span></span>`;
    el.querySelector('span').textContent = message;
    $('#toasts').appendChild(el);
    setTimeout(() => {
        el.classList.add('leaving');
        setTimeout(() => el.remove(), 220);
    }, tone === 'error' ? 7000 : 3500);
}

// ---- Modal ------------------------------------------------------------------------------------

const modal = () => $('#modal');

export function openModal(title, html, { size = '' } = {}) {
    $('#modal-title').textContent = title;
    $('#modal-body').innerHTML = html;
    modal().className = `modal ${size}`;
    if (!modal().open) modal().showModal();
    return $('#modal-body');
}

export function closeModal() {
    if (modal().open) modal().close();
    $('#modal-body').innerHTML = '';
}

// ---- Drawer -----------------------------------------------------------------------------------

const drawer = () => $('#drawer');

export function openDrawer(title, html, footHtml = '') {
    $('#drawer-title').textContent = title;
    $('#drawer-body').innerHTML = html;
    $('#drawer-foot').innerHTML = footHtml;
    $('#drawer-foot').hidden = !footHtml;
    if (!drawer().open) drawer().showModal();
    return drawer();
}

export function closeDrawer() {
    if (drawer().open) drawer().close();
}

export function initDialogs() {
    $('#modal-close').innerHTML = icon('x');
    $('#drawer-close').innerHTML = icon('x');
    $('#modal-close').addEventListener('click', closeModal);
    $('#drawer-close').addEventListener('click', closeDrawer);
    for (const d of [modal(), drawer()]) {
        d.addEventListener('click', (e) => {
            if (e.target === d) d.close(); // click on backdrop
        });
    }
}

/**
 * Side panel with details. sections: [{ title, rows: [[label, html]] }]; actions: [{ label, iconName, onClick, tone }]
 * hero: { title, sub, html (avatar / icon), badges }
 */
export function detailsDrawer({ title, hero, sections, actions = [] }) {
    const heroHtml = hero ? `<div class="drawer-hero">${hero.lead || ''}<div><h3>${hero.title}</h3>${hero.sub ? `<div class="muted">${hero.sub}</div>` : ''}${hero.badges ? `<div class="chips">${hero.badges}</div>` : ''}</div></div>` : '';
    const body = heroHtml + sections.map((s) => {
        const rows = s.rows.filter(([, v]) => v !== undefined);
        if (!rows.length) return '';
        return `${s.title ? `<h4 class="dl-section">${esc(s.title)}</h4>` : ''}<dl class="dl">${rows.map(([k, v]) =>
            `<dt>${esc(k)}</dt><dd>${v === null || v === '' ? DASH : v}</dd>`).join('')}</dl>`;
    }).join('');
    const foot = actions.map((a, i) => `<button type="button" class="btn ${a.tone === 'danger' ? 'btn-danger' : a.tone === 'primary' ? 'btn-primary' : ''}" data-drawer-action="${i}">${a.iconName ? icon(a.iconName) : ''}${esc(a.label)}</button>`).join('');
    const d = openDrawer(title, body, foot);
    $$('[data-drawer-action]', d).forEach((b) => b.addEventListener('click', () => {
        const action = actions[Number(b.dataset.drawerAction)];
        closeDrawer();
        action.onClick();
    }));
}

/** Kept for older callers: rows -> single-section drawer. */
export function detailsDialog(title, rows) {
    detailsDrawer({ title, sections: [{ rows }] });
}

export function confirmDialog(message, confirmLabel = 'Delete', { title = 'Please confirm', tone = 'danger' } = {}) {
    return new Promise((resolve) => {
        const body = openModal(title, `<div class="confirm"><span class="state-icon">${icon(tone === 'danger' ? 'trash-2' : 'circle-help')}</span>
              <p>${esc(message)}</p></div>
            <div class="form-actions">
              <button type="button" class="btn" data-no>Cancel</button>
              <button type="button" class="btn ${tone === 'danger' ? 'btn-danger-solid' : 'btn-primary'}" data-yes>${esc(confirmLabel)}</button>
            </div>`, { size: 'sm' });
        let settled = false;
        const finish = (value) => {
            if (settled) return;
            settled = true;
            closeModal();
            resolve(value);
        };
        modal().addEventListener('close', () => finish(false), { once: true });
        $('[data-no]', body).addEventListener('click', () => finish(false));
        $('[data-yes]', body).addEventListener('click', () => finish(true));
        $('[data-yes]', body).focus();
    });
}

// ---- Dropdown menus ---------------------------------------------------------------------------

/** Wires a toggle button to a .menu element: click / Escape / outside click, focus management. */
export function dropdown(button, menu) {
    const close = () => {
        menu.hidden = true;
        button.setAttribute('aria-expanded', 'false');
    };
    const open = () => {
        menu.hidden = false;
        button.setAttribute('aria-expanded', 'true');
        menu.querySelector('a, button')?.focus();
    };
    button.setAttribute('aria-haspopup', 'true');
    button.setAttribute('aria-expanded', 'false');
    button.addEventListener('click', (e) => {
        e.stopPropagation();
        if (menu.hidden) open();
        else close();
    });
    document.addEventListener('click', (e) => {
        if (!menu.hidden && !menu.contains(e.target)) close();
    });
    menu.addEventListener('click', (e) => {
        if (e.target.closest('a, .menu-item')) close();
    });
    document.addEventListener('keydown', (e) => {
        if (e.key === 'Escape' && !menu.hidden) {
            close();
            button.focus();
        }
    });
    menu.addEventListener('keydown', (e) => {
        if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
        const items = $$('a, button', menu);
        const i = items.indexOf(document.activeElement);
        items[(i + (e.key === 'ArrowDown' ? 1 : items.length - 1)) % items.length]?.focus();
        e.preventDefault();
    });
    return { close };
}

// ---- Forms ------------------------------------------------------------------------------------

/**
 * Field spec: { name, label, type, required, options:[{value,label}], step, min, max, full, hint,
 *               placeholder, numeric (select value as number), onChange(value, form) }
 * Types: text, email, tel, number, date, datetime, select, textarea, checkbox, password, file, section.
 */
function fieldHtml(f, value) {
    if (f.type === 'section') return `<div class="form-section">${esc(f.label)}</div>`;
    const req = f.required ? ' required' : '';
    const star = f.required ? ' <span class="req" aria-hidden="true">*</span>' : '';
    const attrs = `name="${esc(f.name)}"${req}${f.placeholder ? ` placeholder="${esc(f.placeholder)}"` : ''}`
        + `${f.maxlength ? ` maxlength="${f.maxlength}"` : ''}${f.minlength ? ` minlength="${f.minlength}"` : ''}`
        + `${f.autocomplete ? ` autocomplete="${esc(f.autocomplete)}"` : ''}`;
    const hint = f.hint ? `<span class="hint">${esc(f.hint)}</span>` : '';
    const cls = f.type === 'checkbox' ? 'check' : f.full || f.type === 'textarea' ? 'full' : '';
    let input;
    switch (f.type) {
        case 'select': {
            const opts = (f.options || []).map((o) =>
                `<option value="${esc(o.value)}"${String(o.value) === String(value ?? '') ? ' selected' : ''}>${esc(o.label)}</option>`).join('');
            const blank = f.required && !isBlank(value) ? '' : `<option value="">${esc(f.blankLabel || '— Select —')}</option>`;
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
        case 'file':
            input = `<input type="file" ${attrs}${f.accept ? ` accept="${esc(f.accept)}"` : ''}>`;
            break;
        case 'number':
            input = `<input type="number" inputmode="decimal" ${attrs} value="${esc(value ?? '')}" step="${esc(f.step ?? 'any')}"${f.min !== undefined ? ` min="${f.min}"` : ''}${f.max !== undefined ? ` max="${f.max}"` : ''}>`;
            break;
        default:
            input = `<input type="${esc(f.type || 'text')}" ${attrs} value="${esc(value ?? '')}">`;
    }
    return `<label class="${cls}"><span class="label">${esc(f.label)}${star}</span>${input}${hint}</label>`;
}

function readForm(form, fields) {
    const values = {};
    for (const f of fields) {
        if (f.type === 'section') continue;
        const el = form.elements[f.name];
        if (!el) continue;
        if (f.type === 'checkbox') {
            values[f.name] = el.checked;
            continue;
        }
        if (f.type === 'file') {
            values[f.name] = el.files?.[0] || null;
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
        <div data-error></div>
        <div class="form-actions">
          <button type="button" class="btn" data-cancel>Cancel</button>
          <button type="submit" class="btn btn-primary">${esc(submitLabel)}</button>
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
    form.addEventListener('input', (e) => e.target.removeAttribute('aria-invalid'));
    const first = form.querySelector('input:not([type=checkbox]), select, textarea');
    if (first) first.focus();

    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        errorBox.innerHTML = '';
        $$('[aria-invalid]', form).forEach((el) => el.removeAttribute('aria-invalid'));
        if (!form.checkValidity()) {
            const invalid = form.querySelector(':invalid');
            invalid.setAttribute('aria-invalid', 'true');
            const name = invalid.closest('label')?.querySelector('.label')?.textContent?.replace('*', '').trim() || 'the highlighted field';
            errorBox.innerHTML = alertHtml('error', `Please check <strong>${esc(name)}</strong>: ${esc(invalid.validationMessage || 'invalid value')}`);
            invalid.focus();
            return;
        }
        const button = form.querySelector('button[type=submit]');
        button.disabled = true;
        button.classList.add('is-loading');
        try {
            await onSubmit(readForm(form, fields), form);
            closeModal();
        } catch (err) {
            errorBox.innerHTML = alertHtml('error', esc(err.message || 'Saving failed.'));
        } finally {
            button.disabled = false;
            button.classList.remove('is-loading');
        }
    });
    return form;
}

export const options = (values) => values.map((v) => ({ value: v, label: label(v) }));

/** Runs an async button action with a loading state. */
export async function busy(button, fn) {
    button.disabled = true;
    button.classList.add('is-loading');
    try {
        return await fn();
    } finally {
        button.disabled = false;
        button.classList.remove('is-loading');
    }
}
