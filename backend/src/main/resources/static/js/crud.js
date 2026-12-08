// Generic list page: search, filters, pagination, view / add / edit / delete with loading, empty and error states.
import { api } from './api.js';
import {
    $, $$, confirmDialog, debounce, emptyHtml, errorHtml, esc, formDialog, loadingHtml, rowState, state, toast,
} from './ui.js';

/**
 * config = {
 *   endpoint: '/api/vehicles', singular: 'vehicle', plural: 'vehicles', searchPlaceholder,
 *   columns: [{ label, render(item) -> html, className }],
 *   filters: [{ name, label, type: 'select'|'date', options: [{value,label}] }],
 *   fields(item) -> Promise<field specs>, toForm(item) -> values, toRequest(values, item) -> body,
 *   details(item) -> [[label, html]], rowActions(item) -> [{ label, onClick }], before: html (above table)
 * }
 * Returns { root, reload, destroy }.
 */
export function crudPage(container, config) {
    const canEdit = state.user.canEdit;
    const query = { q: '', page: 0, size: 25 };
    for (const f of config.filters || []) query[f.name] = f.initial ?? '';
    const cols = config.columns.length + 1;

    container.innerHTML = `
      ${config.before || ''}
      <div class="panel" data-crud>
        <div class="toolbar">
          <label class="grow">Search
            <input type="search" data-q placeholder="${esc(config.searchPlaceholder || 'Search…')}">
          </label>
          ${(config.filters || []).map(filterHtml).join('')}
          ${canEdit ? `<button type="button" class="btn primary" data-add>+ Add ${esc(config.singular)}</button>` : ''}
        </div>
        <table>
          <thead><tr>${config.columns.map((c) => `<th class="${c.className || ''}">${esc(c.label)}</th>`).join('')}<th>Actions</th></tr></thead>
          <tbody data-rows></tbody>
        </table>
        <div class="pager" data-pager></div>
      </div>`;

    const tbody = $('[data-rows]', container);
    const pager = $('[data-pager]', container);
    let items = [];
    let destroyed = false;
    let requestId = 0;

    async function load() {
        const id = ++requestId;
        tbody.innerHTML = rowState(cols, loadingHtml(`Loading ${config.plural}…`));
        pager.innerHTML = '';
        try {
            const page = await api(config.endpoint, { query });
            if (destroyed || id !== requestId) return;
            items = page.items;
            if (!items.length) {
                const filtered = query.q || (config.filters || []).some((f) => query[f.name]);
                tbody.innerHTML = rowState(cols, emptyHtml(filtered
                    ? `No ${config.plural} match your search or filters.`
                    : `No ${config.plural} yet.${canEdit ? ` Use “Add ${config.singular}” to create the first one.` : ''}`));
            } else {
                tbody.innerHTML = items.map((item, i) => `<tr>
                    ${config.columns.map((c) => `<td class="${c.className || ''}">${c.render(item)}</td>`).join('')}
                    <td><div class="actions">
                      <button type="button" class="btn small" data-view="${i}">View</button>
                      ${canEdit ? `<button type="button" class="btn small" data-edit="${i}">Edit</button>` : ''}
                      ${canEdit ? (config.rowActions ? config.rowActions(item) : []).map((a, j) =>
                        `<button type="button" class="btn small" data-action="${i}:${j}">${esc(a.label)}</button>`).join('') : ''}
                      ${canEdit ? `<button type="button" class="btn small danger" data-delete="${i}">Delete</button>` : ''}
                    </div></td></tr>`).join('');
            }
            renderPager(page);
        } catch (err) {
            if (destroyed || id !== requestId) return;
            tbody.innerHTML = rowState(cols, errorHtml(err.message));
            $('[data-retry]', tbody)?.addEventListener('click', load);
        }
    }

    function renderPager(page) {
        if (page.total <= page.size && page.page === 0) {
            pager.innerHTML = page.total ? `<span>${page.total} ${esc(page.total === 1 ? config.singular : config.plural)}</span>` : '';
            return;
        }
        const first = page.page * page.size + 1;
        const last = Math.min(page.total, first + page.items.length - 1);
        pager.innerHTML = `<span>Showing ${first}–${last} of ${page.total}</span>
            <span class="btns">
              <button type="button" class="btn small" data-prev ${page.page === 0 ? 'disabled' : ''}>← Previous</button>
              <button type="button" class="btn small" data-next ${last >= page.total ? 'disabled' : ''}>Next →</button>
            </span>`;
        $('[data-prev]', pager)?.addEventListener('click', () => { query.page--; load(); });
        $('[data-next]', pager)?.addEventListener('click', () => { query.page++; load(); });
    }

    async function edit(item) {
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
            values: item ? config.toForm(item) : (config.defaults ? config.defaults() : {}),
            submitLabel: item ? 'Save changes' : `Add ${config.singular}`,
            onSubmit: async (values) => {
                const body = config.toRequest ? config.toRequest(values, item) : values;
                if (item) {
                    await api(`${config.endpoint}/${item.id}`, { method: 'PUT', body });
                    toast(`${capitalize(config.singular)} updated`, 'ok');
                } else {
                    await api(config.endpoint, { method: 'POST', body });
                    toast(`${capitalize(config.singular)} added`, 'ok');
                }
                load();
                config.onChange?.();
            },
        });
    }

    async function remove(item) {
        if (!(await confirmDialog(`Delete this ${config.singular}? This cannot be undone.`))) return;
        try {
            await api(`${config.endpoint}/${item.id}`, { method: 'DELETE' });
            toast(`${capitalize(config.singular)} deleted`, 'ok');
            load();
            config.onChange?.();
        } catch (err) {
            toast(err.message, 'error');
        }
    }

    // Listen on this page's own panel: the container outlives the page, and a listener left
    // on it would keep firing on later pages (e.g. "+ Add trip" opening the vehicle form).
    $('[data-crud]', container).addEventListener('click', (e) => {
        const target = e.target.closest('button');
        if (!target) return;
        if (target.matches('[data-add]')) edit(null);
        else if (target.dataset.view !== undefined) config.view(items[Number(target.dataset.view)]);
        else if (target.dataset.edit !== undefined) edit(items[Number(target.dataset.edit)]);
        else if (target.dataset.delete !== undefined) remove(items[Number(target.dataset.delete)]);
        else if (target.dataset.action !== undefined) {
            const [i, j] = target.dataset.action.split(':').map(Number);
            config.rowActions(items[i])[j].onClick(items[i], load);
        }
    });

    $('[data-q]', container).addEventListener('input', debounce((e) => {
        query.q = e.target.value.trim();
        query.page = 0;
        load();
    }));
    for (const el of $$('[data-filter]', container)) {
        el.addEventListener('change', () => {
            query[el.dataset.filter] = el.value;
            query.page = 0;
            load();
        });
    }

    load();
    return {
        reload: load,
        destroy() { destroyed = true; },
    };
}

function filterHtml(f) {
    if (f.type === 'date') {
        return `<label>${esc(f.label)}<input type="date" data-filter="${esc(f.name)}" value="${esc(f.initial || '')}"></label>`;
    }
    return `<label>${esc(f.label)}<select data-filter="${esc(f.name)}">
        <option value="">All</option>
        ${f.options.map((o) => `<option value="${esc(o.value)}">${esc(o.label)}</option>`).join('')}
      </select></label>`;
}

function capitalize(s) {
    return s.charAt(0).toUpperCase() + s.slice(1);
}

/** Cached option lists for selects (vehicles, drivers), refreshed per page visit. */
export async function lookups() {
    const [vehicles, drivers] = await Promise.all([api('/api/vehicles/options'), api('/api/drivers/options')]);
    return {
        vehicles,
        drivers,
        vehicleOptions: vehicles.map((v) => ({ value: v.id, label: v.name ? `${v.registrationNumber} (${v.name})` : v.registrationNumber })),
        driverOptions: drivers.map((d) => ({ value: d.id, label: d.status === 'ACTIVE' ? d.name : `${d.name} (${d.status.toLowerCase().replace('_', ' ')})` })),
    };
}
