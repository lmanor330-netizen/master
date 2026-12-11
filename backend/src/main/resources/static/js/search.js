// Global search (Ctrl+K / ⌘K or the header button): pages the user may open, plus vehicles, drivers, trips,
// GPS devices and geofences from /api/search (filtered by permission on the server).
import { api } from './api.js';
import { NAVIGATION } from './config.js';
import { $, $$, closeModal, esc, icon, openModal, state } from './ui.js';

const can = (p) => !p || (state.user?.permissions || []).includes(p);

function pageResults(q) {
    const term = q.toLowerCase();
    const out = [];
    for (const group of NAVIGATION) {
        for (const item of group.items) {
            if (!can(item.perm)) continue;
            const hay = `${item.label} ${item.title} ${item.subtitle || ''}`.toLowerCase();
            if (!term || hay.includes(term)) {
                out.push({ group: 'Pages', title: item.label, subtitle: group.label, link: `#/${item.route}`, icon: item.icon });
            }
        }
    }
    return term ? out.slice(0, 6) : out.slice(0, 8);
}

let timer = null;
let seq = 0;

export function openSearch() {
    const body = openModal('Search', `
        <div class="search-box">
          <label class="input-icon"><span class="sr-only">Search FleetPro</span>${icon('search')}
            <input class="input" type="search" data-q placeholder="Vehicle number, driver, phone, device IMEI, place, page…" autocomplete="off" maxlength="80"
              role="combobox" aria-expanded="true" aria-controls="search-results" aria-autocomplete="list"></label>
          <div id="search-results" class="search-results" role="listbox" aria-label="Results"></div>
          <p class="muted small search-help"><kbd>↑</kbd> <kbd>↓</kbd> to move · <kbd>Enter</kbd> to open · <kbd>Esc</kbd> to close</p>
        </div>`, { size: 'search-modal' });
    const input = $('[data-q]', body);
    const results = $('#search-results', body);
    let items = [];
    let active = 0;

    const paint = (loading) => {
        if (!items.length) {
            results.innerHTML = loading ? '<p class="muted small search-empty">Searching…</p>'
                : `<p class="muted small search-empty">${input.value.trim().length < 2 ? 'Type at least 2 characters to search records.' : 'Nothing found.'}</p>`;
            return;
        }
        let lastGroup = null;
        results.innerHTML = items.map((r, i) => {
            const head = r.group !== lastGroup ? `<div class="search-group">${esc(r.group)}</div>` : '';
            lastGroup = r.group;
            return `${head}<a class="search-item${i === active ? ' is-active' : ''}" role="option" id="sr-${i}" aria-selected="${i === active}" href="${esc(r.link)}" data-i="${i}">
                <span class="search-icon">${icon(r.icon || 'circle-dot')}</span>
                <span class="search-text"><span class="search-title">${esc(r.title)}</span>${r.subtitle ? `<span class="search-sub">${esc(r.subtitle)}</span>` : ''}</span>
                ${icon('chevron-right')}</a>`;
        }).join('') + (loading ? '<p class="muted small search-empty">Searching records…</p>' : '');
        input.setAttribute('aria-activedescendant', `sr-${active}`);
        $$('.search-item', results).forEach((a) => a.addEventListener('mousemove', () => {
            if (active !== Number(a.dataset.i)) {
                active = Number(a.dataset.i);
                paint(false);
            }
        }));
    };

    const run = () => {
        const q = input.value.trim();
        const my = ++seq;
        items = pageResults(q);
        active = 0;
        if (q.length < 2) {
            paint(false);
            return;
        }
        paint(true);
        clearTimeout(timer);
        timer = setTimeout(async () => {
            try {
                const found = await api(`/api/search?q=${encodeURIComponent(q)}`);
                if (my !== seq) return;
                items = [...found, ...pageResults(q)];
            } catch {
                if (my !== seq) return;
            }
            paint(false);
        }, 200);
    };

    input.addEventListener('input', run);
    input.addEventListener('keydown', (e) => {
        if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
            e.preventDefault();
            if (!items.length) return;
            active = (active + (e.key === 'ArrowDown' ? 1 : items.length - 1)) % items.length;
            paint(false);
            $(`#sr-${active}`, results)?.scrollIntoView({ block: 'nearest' });
        } else if (e.key === 'Enter') {
            e.preventDefault();
            const r = items[active];
            if (r) {
                closeModal();
                window.location.hash = r.link;
            }
        }
    });
    results.addEventListener('click', (e) => {
        if (e.target.closest('.search-item')) closeModal();
    });
    run();
    input.focus();
}

let wired = false;

/** Header button and keyboard shortcut. */
export function initSearch() {
    const btn = $('#search-btn');
    const mac = /Mac|iPhone|iPad/.test(navigator.platform || '');
    btn.innerHTML = `${icon('search')}<span class="label">Search</span><kbd>${mac ? '⌘' : 'Ctrl'} K</kbd>`;
    if (wired) return;
    wired = true;
    btn.addEventListener('click', openSearch);
    document.addEventListener('keydown', (e) => {
        if (!state.user) return;
        if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
            e.preventDefault();
            openSearch();
        } else if (e.key === '/' && !e.target.closest('input, textarea, select, [contenteditable]') && !$('#modal').open) {
            e.preventDefault();
            openSearch();
        }
    });
}
