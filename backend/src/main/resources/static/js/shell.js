// Application shell: sidebar navigation, header (breadcrumbs, GPS status, notifications, theme, user menu).
// Everything is generated from NAVIGATION and APP in config.js.
import { api } from './api.js';
import { APP, NAVIGATION, SUB_PAGES } from './config.js';
import { effectiveTheme, onThemeChange, setAccent, setTheme } from './theme.js';
import { $, $$, avatarHtml, dropdown, esc, fmtAgo, icon, label, state } from './ui.js';

const SIDEBAR_KEY = 'fleetpro.sidebar';

/** Brand mark: route line with a location dot on the accent colour. */
export const BRAND_MARK = `<svg class="brand-mark" viewBox="0 0 32 32" aria-hidden="true">
    <rect class="mark-bg" width="32" height="32" rx="8"/>
    <path class="mark-fg" d="M8 23c3.5 0 4-6 8-6s4.5-6 8-6"/>
    <circle class="mark-dot" cx="8" cy="23" r="2.4"/><circle class="mark-dot" cx="24" cy="11" r="2.4"/>
  </svg>`;

export function brandHtml(withCompany = true) {
    return `<a class="brand" href="#/${APP.defaultRoute}" aria-label="${esc(APP.productName)} home">${BRAND_MARK}
        <span class="brand-text"><span class="brand-name">${esc(APP.productName)}</span>
        ${withCompany ? `<span class="brand-company" data-company>${esc(state.config.companyName || APP.tagline)}</span>` : ''}</span></a>`;
}

export const pageMeta = (route) => {
    for (const group of NAVIGATION) {
        const item = group.items.find((i) => i.route === route);
        if (item) return { ...item, group: group.label };
    }
    const sub = SUB_PAGES[route];
    if (sub) {
        const parent = pageMeta(sub.parent);
        return parent ? { ...sub, route, group: parent.group, parentMeta: parent } : null;
    }
    return null;
};

let gpsTimer = null;
let alertsTimer = null;
let lastLiveUpdate = 0;
let wired = false;
let logoutHandler = () => {};

/** Builds the sidebar and header once after sign-in. */
export function initShell({ onLogout }) {
    logoutHandler = onLogout;
    renderUser();
    applyBranding();
    startStatusPolling();
    if (!wired) {
        wireOnce();
        wired = true;
    }
}

function renderUser() {
    $('#app-view').classList.toggle('is-collapsed', document.documentElement.classList.contains('nav-collapsed'));
    $('#sidebar-brand').innerHTML = brandHtml();
    $('#sidebar-collapse').innerHTML = icon('chevrons-left');
    $('#nav').innerHTML = NAVIGATION.map((group) => `<div class="nav-group">
        <div class="nav-group-label"><span>${esc(group.label)}</span></div>
        ${group.items.map((item) => `<a class="nav-link" href="#/${item.route}" data-route="${item.route}" data-tooltip="${esc(item.label)}">
            ${icon(item.icon)}<span class="label">${esc(item.label)}</span>${item.route === 'maintenance' ? '<span class="nav-badge" data-maint-badge hidden></span>' : ''}</a>`).join('')}
      </div>`).join('');

    // Profile (sidebar foot) and user menu (header) share the same actions
    const user = state.user;
    const name = user.fullName || user.username;
    $('#profile').innerHTML = `${avatarHtml(name)}<span class="profile-text"><span class="profile-name">${esc(name)}</span>
        <span class="profile-role">${esc(label(user.role))}</span></span>${icon('ellipsis')}`;
    $('#profile').setAttribute('data-tooltip', name);
    const menuItems = `<div class="menu-user">${avatarHtml(name)}<div><strong>${esc(name)}</strong><small>${esc(user.username)} · ${esc(label(user.role))}</small></div></div>
        <div class="menu-sep"></div>
        <a class="menu-item" href="#/settings?tab=account">${icon('user')}My account</a>
        <a class="menu-item" href="#/settings?tab=appearance">${icon('palette')}Appearance</a>
        ${user.admin ? `<a class="menu-item" href="#/settings">${icon('settings')}Settings</a>` : ''}
        <div class="menu-sep"></div>
        <button type="button" class="menu-item danger" data-logout>${icon('log-out')}Sign out</button>`;
    $('#profile-menu').innerHTML = menuItems;
    $('#user-menu').innerHTML = menuItems;
    $('#user-btn').innerHTML = `${avatarHtml(name)}${icon('chevron-down')}`;
    $('#user-btn').setAttribute('aria-label', `Account menu for ${name}`);
    $('#notif-btn').innerHTML = `${icon('bell')}<span class="count" data-notif-count hidden></span>`;
    $('#notif-menu').innerHTML = '';
}

function wireOnce() {
    const app = $('#app-view');
    // Collapse (desktop) and slide-in navigation (tablet / mobile)
    $('#sidebar-collapse').addEventListener('click', () => {
        const collapsed = app.classList.toggle('is-collapsed');
        document.documentElement.classList.toggle('nav-collapsed', collapsed);
        $('#sidebar-collapse').setAttribute('aria-label', collapsed ? 'Expand sidebar' : 'Collapse sidebar');
        try {
            localStorage.setItem(SIDEBAR_KEY, collapsed ? 'collapsed' : 'expanded');
        } catch {
            // ignore
        }
        window.dispatchEvent(new Event('resize')); // maps and charts re-measure
    });
    const setNav = (open) => {
        app.classList.toggle('nav-open', open);
        $('#menu-toggle').setAttribute('aria-expanded', String(open));
    };
    $('#menu-toggle').innerHTML = icon('menu');
    $('#menu-toggle').addEventListener('click', () => setNav(!app.classList.contains('nav-open')));
    $('#sidebar-backdrop').addEventListener('click', () => setNav(false));
    document.addEventListener('keydown', (e) => {
        if (e.key === 'Escape' && app.classList.contains('nav-open')) setNav(false);
    });

    dropdown($('#profile'), $('#profile-menu'));
    dropdown($('#user-btn'), $('#user-menu'));
    for (const menu of [$('#profile-menu'), $('#user-menu')]) {
        menu.addEventListener('click', (e) => {
            if (e.target.closest('[data-logout]')) logoutHandler();
        });
    }

    // Theme toggle
    const themeBtn = $('#theme-toggle');
    const paintTheme = () => {
        const dark = effectiveTheme() === 'dark';
        themeBtn.innerHTML = icon(dark ? 'sun' : 'moon');
        themeBtn.setAttribute('aria-label', dark ? 'Switch to light theme' : 'Switch to dark theme');
        themeBtn.setAttribute('data-tooltip', dark ? 'Light theme' : 'Dark theme');
    };
    themeBtn.addEventListener('click', () => setTheme(effectiveTheme() === 'dark' ? 'light' : 'dark'));
    onThemeChange(paintTheme);
    paintTheme();

    dropdown($('#notif-btn'), $('#notif-menu'));
}

/** Company name and accent colour chosen in Settings → Appearance. */
export function applyBranding() {
    setAccent(state.config.accentColor);
    $$('[data-company]').forEach((el) => { el.textContent = state.config.companyName || APP.tagline; });
}

export function setActiveRoute(route) {
    const meta = pageMeta(route);
    const navRoute = meta.parentMeta ? meta.parentMeta.route : route;
    $$('#nav .nav-link').forEach((a) => {
        const active = a.dataset.route === navRoute;
        a.classList.toggle('is-active', active);
        if (active) a.setAttribute('aria-current', 'page');
        else a.removeAttribute('aria-current');
    });
    $('#app-view').classList.remove('nav-open');
    $('#menu-toggle').setAttribute('aria-expanded', 'false');
    $('#page-title').textContent = meta.title;
    $('#breadcrumbs').innerHTML = `<a href="#/${APP.defaultRoute}">${esc(APP.productName)}</a>${icon('chevron-right')}<span>${esc(meta.group)}</span>
        ${meta.parentMeta ? `${icon('chevron-right')}<a href="#/${meta.parentMeta.route}">${esc(meta.parentMeta.title)}</a>` : ''}
        ${meta.title !== meta.group ? `${icon('chevron-right')}<span aria-current="page">${esc(meta.title)}</span>` : ''}`;
    document.title = `${meta.title} · ${APP.productName}`;
    return meta;
}

// ---- GPS status pill -------------------------------------------------------------------------

const GPS_TEXT = {
    LIVE: ['live', 'Live GPS', 'Real-time positions from Traccar'],
    DEMO: ['demo', 'Demo data', 'Simulated positions — not real GPS data'],
    UNAVAILABLE: ['unavailable', 'GPS unavailable', 'Live GPS data is unavailable'],
};

/** Updates the header GPS pill from a /api/live snapshot (pages with live data call this every refresh). */
export function setGpsStatus(snapshot, { fromPage = true } = {}) {
    const pill = $('#gps-status');
    if (!pill) return;
    if (fromPage) lastLiveUpdate = Date.now();
    const [cls, text, title] = GPS_TEXT[snapshot?.source] || GPS_TEXT.UNAVAILABLE;
    pill.className = `gps-pill ${cls}`;
    pill.innerHTML = `<span class="label">${esc(text)}</span>`;
    const detail = snapshot?.message ? `${title}. ${snapshot.message}` : title;
    pill.setAttribute('title', snapshot?.fetchedAt ? `${detail} (updated ${fmtAgo(snapshot.fetchedAt)})` : detail);
    pill.setAttribute('aria-label', `GPS status: ${text}`);
    pill.hidden = false;
}

/** Re-reads the GPS status now (e.g. after Traccar or demo settings change). */
export function refreshGpsStatus() {
    lastLiveUpdate = 0;
    return pollGps();
}

async function pollGps() {
    if (!state.user || document.hidden || Date.now() - lastLiveUpdate < APP.statusRefreshMs / 2) return;
    try {
        setGpsStatus(await api('/api/live'), { fromPage: false });
    } catch {
        setGpsStatus({ source: 'UNAVAILABLE' }, { fromPage: false });
    }
}

// ---- Notifications ---------------------------------------------------------------------------

const NOTIF_ICON = {
    OVERSPEED: 'gauge', GEOFENCE_ENTER: 'hexagon', GEOFENCE_EXIT: 'hexagon', OFFLINE: 'wifi-off', UNEXPECTED_MOVEMENT: 'siren',
    IDLING: 'hourglass', LONG_STOP: 'octagon-alert', IGNITION_ON: 'key', IGNITION_OFF: 'key', LOW_BATTERY: 'battery-low', LOW_FUEL: 'fuel',
    MAINTENANCE_DUE: 'wrench', DOCUMENT_EXPIRY: 'file-badge', LICENCE_EXPIRY: 'id-card',
};

/** Notification bell: unread alerts of the last 30 days (from /api/notifications), and the sidebar maintenance badge. */
export async function refreshAlerts() {
    if (!state.user) return;
    let n;
    try {
        n = await api('/api/notifications');
    } catch {
        return; // keep the previous list
    }
    const count = $('[data-notif-count]');
    count.textContent = n.unread > 99 ? '99+' : String(n.unread);
    count.hidden = !n.unread;
    count.classList.toggle('critical', n.unreadCritical > 0);
    $('#notif-btn').setAttribute('aria-label', n.unread ? `Notifications: ${n.unread} unread alerts` : 'Notifications');
    const maint = n.items.filter((a) => a.type === 'MAINTENANCE_DUE' && a.severity === 'CRITICAL' && a.open).length;
    const badgeEl = $('[data-maint-badge]');
    if (badgeEl) {
        badgeEl.textContent = String(maint);
        badgeEl.hidden = !maint;
        badgeEl.setAttribute('title', `${maint} overdue service${maint === 1 ? '' : 's'}`);
    }
    const tone = (a) => (a.severity === 'CRITICAL' ? 'critical' : a.severity === 'WARNING' ? 'warning' : 'info');
    $('#notif-menu').innerHTML = `<div class="notif-head"><strong>Notifications</strong>
        <span class="notif-actions">${n.unread ? `<span class="muted small">${n.unread} unread${n.unreadCritical ? ` · ${n.unreadCritical} critical` : ''}</span>
          <button class="btn btn-sm btn-ghost" type="button" data-notif-read-all>Mark all read</button>` : ''}</span></div>
      ${n.items.length ? `<ul class="feed">${n.items.map((a) => `<li class="${a.read ? '' : 'is-unread'}"><a class="feed-link" href="${esc(a.link || '#/alerts')}" data-notif="${a.id}">
          <span class="feed-icon ${tone(a)}">${icon(NOTIF_ICON[a.type] || 'bell')}</span>
          <span class="feed-main"><span class="feed-title">${esc(a.title)}</span><span class="feed-sub">${esc(a.message || a.typeLabel)} · ${esc(fmtAgo(a.occurredAt))}</span></span>
          ${a.read ? '' : '<span class="unread-dot" aria-label="Unread"></span>'}</a></li>`).join('')}</ul>`
        : `<div class="state compact"><span class="state-icon">${icon('circle-check')}</span><p>You're all caught up. No alerts in the last 30 days.</p></div>`}
      <div class="notif-foot"><a href="#/alerts">View all alerts</a>${(state.user.permissions || []).includes('GPS_MANAGE') ? '<a href="#/alerts?tab=rules">Alert rules</a>' : ''}</div>`;
    $$('[data-notif]', $('#notif-menu')).forEach((link) => link.addEventListener('click', () => {
        api('/api/notifications/read', { method: 'POST', body: { ids: [Number(link.dataset.notif)] } }).then(refreshAlerts).catch(() => {});
    }));
    $('[data-notif-read-all]', $('#notif-menu'))?.addEventListener('click', (e) => {
        e.stopPropagation();
        api('/api/notifications/read-all', { method: 'POST' }).then(refreshAlerts).catch(() => {});
    });
}

function startStatusPolling() {
    stopStatusPolling();
    setGpsStatus(null, { fromPage: false });
    $('#gps-status').hidden = true;
    lastLiveUpdate = 0;
    setTimeout(pollGps, 1200); // let the page's own requests go first
    gpsTimer = setInterval(pollGps, APP.statusRefreshMs);
    refreshAlerts();
    alertsTimer = setInterval(refreshAlerts, APP.alertsRefreshMs);
}

export function stopStatusPolling() {
    clearInterval(gpsTimer);
    clearInterval(alertsTimer);
}
