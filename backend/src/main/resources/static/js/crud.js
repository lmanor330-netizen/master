// Generic records table: search, filters, sortable columns, pagination with page size, details panel,
// add / edit / delete with loading (skeleton), empty and error states. Used by every list page.
import { api } from './api.js';
import { APP } from './config.js';
import {
    $, $$, confirmDialog, debounce, emptyHtml, errorHtml, esc, formDialog, icon, rowState, skeletonRows, state, toast,
} from './ui.js';

/**
 * config = {
 *   endpoint, singular, plural, searchPlaceholder, emptyIcon,
 *   columns: [{ label, render(item) -> html, className, sort: 'apiSortKey' }],
 *   filters: [{ name, label, type: 'select'|'date', options: [{value,label}], initial }],
 *   defaultSort: 'key,dir',
 *   fields(item) -> Promise<field specs>, toForm(item), toRequest(values, item), defaults(),
 *   view(item, { reload, edit, remove }), rowActions(item) -> [{ label, iconName, onClick(item, reload) }],
 *   onChange(), before: html above the table card, title: card title,
 *   addLabel: text of the add button, onAdd(): replaces the add form (e.g. open a wizard), onEdit(item, reload),
 *   onDelete(item, reload): replaces the delete confirmation, toPage(response): list response -> page
 *   (for endpoints that wrap the page), onData(response): called with every list response,
 *   rowLink(item): when set, clicking a row opens this URL instead of the details panel
 * }
 * Returns { reload, destroy, setFilter(name, value) }.
 */
export function crudPage(container, config) {
    // Pages decide who may change their records (e.g. Fuel and Expenses: finance permission).
    const canEdit = config.canEdit ?? state.user.canEdit;
    const query = { q: '', page: 0, size: APP.defaultPageSize, sort: config.defaultSort || '' };
    for (const f of config.filters || []) query[f.name] = f.initial ?? '';
    const cols = config.columns.length + 1;
    const addLabel = config.addLabel || `Add ${config.singular}`;

    container.innerHTML = `
      ${config.before || ''}
      <section class="card" data-crud>
        <div class="toolbar">
          <label class="field grow"><span class="sr-only">Search</span>
            <span class="input-icon">${icon('search')}<input class="input" type="search" data-q placeholder="${esc(config.searchPlaceholder || 'Search…')}" aria-label="Search ${esc(config.plural)}"></span>
          </label>
          ${(config.filters || []).map(filterHtml).join('')}
          <button type="button" class="btn btn-ghost" data-clear hidden>${icon('x')}Clear</button>
          ${canEdit ? `<button type="button" class="btn btn-primary" data-add>${icon('plus')}${esc(addLabel)}</button>` : ''}
        </div>
        <div class="table-wrap">
          <table class="data">
            <thead><tr>${config.columns.map(headerHtml).join('')}<th class="num"><span class="sr-only">Actions</span></th></tr></thead>
            <tbody data-rows></tbody>
          </table>
        </div>
        <div class="pagination" data-pager></div>
      </section>`;

    const card = $('[data-crud]', container);
    const tbody = $('[data-rows]', card);
    const pager = $('[data-pager]', card);
    let items = [];
    let destroyed = false;
    let requestId = 0;

    const filtered = () => query.q || (config.filters || []).some((f) => query[f.name]);

    async function load() {
        const id = ++requestId;
        tbody.innerHTML = skeletonRows(cols, 6);
        $('[data-clear]', card).hidden = !filtered();
        updateSortHeaders();
        try {
            const response = await api(config.endpoint, { query });
            if (destroyed || id !== requestId) return;
            const page = config.toPage ? config.toPage(response) : response;
            config.onData?.(response);
            items = page.items;
            if (!items.length) {
                tbody.innerHTML = rowState(cols, filtered()
                    ? emptyHtml(`No ${config.plural} match your search or filters.`, { title: 'No matches', iconName: 'search',
                        action: `<button type="button" class="btn btn-sm" data-clear-empty>${icon('x')}Clear filters</button>` })
                    : emptyHtml(canEdit ? `Add your first ${config.singular} to get started.` : `No ${config.plural} have been added yet.`,
                        { title: `No ${config.plural} yet`, iconName: config.emptyIcon || 'package',
                            action: canEdit ? `<button type="button" class="btn btn-primary btn-sm" data-add>${icon('plus')}${esc(addLabel)}</button>` : '' }));
            } else {
                tbody.innerHTML = items.map((item, i) => `<tr class="is-clickable" data-row="${i}">
                    ${config.columns.map((c) => `<td class="${c.className || ''}">${c.render(item)}</td>`).join('')}
                    <td class="actions-cell"><div class="row-actions">
                      ${canEdit ? (config.rowActions ? config.rowActions(item) : []).map((a, j) =>
                        `<button type="button" class="btn btn-sm" data-action="${i}:${j}">${a.iconName ? icon(a.iconName) : ''}${esc(a.label)}</button>`).join('') : ''}
                      <button type="button" class="btn btn-ghost btn-icon btn-sm" data-view="${i}" aria-label="View details" data-tooltip="View">${icon('eye')}</button>
                      ${canEdit ? `<button type="button" class="btn btn-ghost btn-icon btn-sm" data-edit="${i}" aria-label="Edit" data-tooltip="Edit">${icon('pencil')}</button>
                      <button type="button" class="btn btn-ghost btn-icon btn-sm btn-danger" data-delete="${i}" aria-label="Delete" data-tooltip="Delete">${icon('trash-2')}</button>` : ''}
                    </div></td></tr>`).join('');
            }
            renderPager(page);
        } catch (err) {
            if (destroyed || id !== requestId) return;
            tbody.innerHTML = rowState(cols, errorHtml(err.message));
            pager.innerHTML = '';
        }
    }

    function renderPager(page) {
        if (!page.total) {
            pager.hidden = true;
            return;
        }
        pager.hidden = false;
        const first = page.page * page.size + 1;
        const last = Math.min(page.total, first + page.items.length - 1);
        const pages = Math.max(1, Math.ceil(page.total / page.size));
        pager.innerHTML = `<span>Showing <strong>${first}–${last}</strong> of <strong>${page.total}</strong> ${esc(page.total === 1 ? config.singular : config.plural)}</span>
            <span class="pages">
              <label class="nowrap">Rows <select class="select" data-size aria-label="Rows per page">${APP.pageSizes.map((s) => `<option${s === page.size ? ' selected' : ''}>${s}</option>`).join('')}</select></label>
              <span class="nowrap">Page ${page.page + 1} of ${pages}</span>
              <button type="button" class="btn btn-sm btn-icon" data-prev aria-label="Previous page" ${page.page === 0 ? 'disabled' : ''}>${icon('chevron-left')}</button>
              <button type="button" class="btn btn-sm btn-icon" data-next aria-label="Next page" ${last >= page.total ? 'disabled' : ''}>${icon('chevron-right')}</button>
            </span>`;
        $('[data-prev]', pager).addEventListener('click', () => { query.page--; load(); });
        $('[data-next]', pager).addEventListener('click', () => { query.page++; load(); });
        $('[data-size]', pager).addEventListener('change', (e) => { query.size = Number(e.target.value); query.page = 0; load(); });
    }

    function updateSortHeaders() {
        const [key, dir] = (query.sort || '').split(',');
        $$('[data-sort]', card).forEach((b) => {
            const active = b.dataset.sort === key;
            b.classList.toggle('is-sorted', active);
            b.querySelector('.icon')?.remove();
            b.insertAdjacentHTML('beforeend', icon(active ? (dir === 'desc' ? 'arrow-down' : 'arrow-up') : 'arrow-up-down', { size: 13 }));
            b.closest('th').setAttribute('aria-sort', active ? (dir === 'desc' ? 'descending' : 'ascending') : 'none');
        });
    }

    async function edit(item) {
        if (!item && config.onAdd) {
            config.onAdd();
            return;
        }
        if (item && config.onEdit) {
            config.onEdit(item, load);
            return;
        }
        let fields;
        try {
            fields = await config.fields(item);
        } catch (err) {
            toast(err.message, 'error');
            return;
        }
        formDialog({
            title: item ? `Edit ${config.singular}` : `Add ${config.singular}`,
            fields,
            values: flatten(item ? config.toForm(item) : (config.defaults ? config.defaults() : {})),
            submitLabel: item ? 'Save changes' : `Add ${config.singular}`,
            onSubmit: async (values) => {
                const body = nest(config.toRequest ? config.toRequest(values, item) : values);
                if (item) {
                    await api(`${config.endpoint}/${item.id}`, { method: 'PUT', body });
                    toast(`${capitalize(config.singular)} updated`, 'success');
                } else {
                    await api(config.endpoint, { method: 'POST', body });
                    toast(`${capitalize(config.singular)} added`, 'success');
                }
                load();
                config.onChange?.();
            },
        });
    }

    async function remove(item) {
        if (config.onDelete) {
            config.onDelete(item, load);
            return;
        }
        if (!(await confirmDialog(`Delete this ${config.singular}? This cannot be undone.`, 'Delete', { title: `Delete ${config.singular}` }))) return;
        try {
            await api(`${config.endpoint}/${item.id}`, { method: 'DELETE' });
            toast(`${capitalize(config.singular)} deleted`, 'success');
            load();
            config.onChange?.();
        } catch (err) {
            toast(err.message, 'error');
        }
    }

    const view = (item) => config.view(item, { reload: load, edit: () => edit(item), remove: () => remove(item), canEdit });

    function clearFilters() {
        query.q = '';
        $('[data-q]', card).value = '';
        for (const f of config.filters || []) {
            query[f.name] = '';
            const el = $(`[data-filter="${f.name}"]`, card);
            if (el) el.value = '';
        }
        query.page = 0;
        config.onFilter?.(query);
        load();
    }

    // Listen on this page's own card: the page container outlives the page.
    card.addEventListener('click', (e) => {
        const target = e.target.closest('button, tr[data-row]');
        if (!target) return;
        if (target.matches('[data-add]')) edit(null);
        else if (target.matches('[data-clear], [data-clear-empty]')) clearFilters();
        else if (target.dataset.sort) {
            const [key, dir] = (query.sort || '').split(',');
            query.sort = key === target.dataset.sort ? `${key},${dir === 'desc' ? 'asc' : 'desc'}` : `${target.dataset.sort},asc`;
            query.page = 0;
            load();
        } else if (target.dataset.view !== undefined) view(items[Number(target.dataset.view)]);
        else if (target.dataset.edit !== undefined) edit(items[Number(target.dataset.edit)]);
        else if (target.dataset.delete !== undefined) remove(items[Number(target.dataset.delete)]);
        else if (target.dataset.action !== undefined) {
            const [i, j] = target.dataset.action.split(':').map(Number);
            config.rowActions(items[i])[j].onClick(items[i], load);
        } else if (target.dataset.row !== undefined && !e.target.closest('a')) {
            const item = items[Number(target.dataset.row)];
            const link = config.rowLink?.(item);
            if (link) window.location.hash = link;
            else view(item);
        }
    });

    $('[data-q]', card).addEventListener('input', debounce((e) => {
        query.q = e.target.value.trim();
        query.page = 0;
        load();
    }));
    for (const el of $$('[data-filter]', card)) {
        el.addEventListener('change', () => {
            query[el.dataset.filter] = el.value;
            query.page = 0;
            config.onFilter?.(query);
            load();
        });
    }

    load();
    return {
        reload: load,
        destroy() { destroyed = true; },
        /** Sets one or more filters ({ name: value }) and reloads once. */
        setFilters(values) {
            for (const [name, value] of Object.entries(values)) {
                query[name] = value ?? '';
                const el = $(`[data-filter="${name}"]`, card);
                if (el) el.value = value ?? '';
            }
            query.page = 0;
            config.onFilter?.(query);
            load();
        },
        setFilter(name, value) {
            this.setFilters({ [name]: value });
        },
        query,
    };
}

function headerHtml(c) {
    const cls = c.className || '';
    if (!c.sort) return `<th class="${cls}">${esc(c.label)}</th>`;
    return `<th class="${cls}" aria-sort="none"><button type="button" class="sort-btn" data-sort="${esc(c.sort)}">${esc(c.label)}</button></th>`;
}

function filterHtml(f) {
    if (f.type === 'date') {
        return `<label class="field"><span>${esc(f.label)}</span><input class="input" type="date" data-filter="${esc(f.name)}" value="${esc(f.initial || '')}"></label>`;
    }
    return `<label class="field"><span>${esc(f.label)}</span><select class="select" data-filter="${esc(f.name)}">
        <option value="">${esc(f.allLabel || 'All')}</option>
        ${f.options.map((o) => `<option value="${esc(o.value)}"${String(o.value) === String(f.initial ?? '') ? ' selected' : ''}>${esc(o.label)}</option>`).join('')}
      </select></label>`;
}

function capitalize(s) {
    return s.charAt(0).toUpperCase() + s.slice(1);
}

/** Option lists for selects (vehicles, drivers), refreshed per page visit. */
/**
 * Form fields named "group.field" edit nested request objects (e.g. vehicle "details.insuranceExpiry"):
 * flatten() turns a record into form values, nest() turns form values back into the request body.
 */
export function flatten(obj, prefix = '', out = {}) {
    for (const [k, v] of Object.entries(obj || {})) {
        out[prefix + k] = v;
        if (v && typeof v === 'object' && !Array.isArray(v)) flatten(v, `${prefix}${k}.`, out);
    }
    return out;
}

export function nest(values) {
    const out = {};
    for (const [k, v] of Object.entries(values || {})) {
        if (!k.includes('.')) {
            if (!(k in out)) out[k] = v;
            continue;
        }
        const [group, field] = k.split('.', 2);
        if (!out[group] || typeof out[group] !== 'object') out[group] = {};
        out[group][field] = v;
    }
    return out;
}

/** Signed-in user may do this (permission names from the server, e.g. 'FINANCE_EDIT'). */
export const can = (permission) => (state.user?.permissions || []).includes(permission);

export async function lookups() {
    const [vehicles, drivers] = await Promise.all([api('/api/vehicles/options'), api('/api/drivers/options')]);
    return {
        vehicles,
        drivers,
        vehicleOptions: vehicles.map((v) => ({ value: v.id, label: v.name ? `${v.registrationNumber} (${v.name})` : v.registrationNumber })),
        driverOptions: drivers.map((d) => ({ value: d.id, label: d.status === 'ACTIVE' ? d.name : `${d.name} (${d.status.toLowerCase().replace('_', ' ')})` })),
    };
}

export const emptyRefs = { vehicles: [], drivers: [], vehicleOptions: [], driverOptions: [] };
