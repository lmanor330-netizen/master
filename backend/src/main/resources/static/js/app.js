// FleetPro single-page app: session check, sign-in / sign-out and hash routing.
import { api, onUnauthorized } from './api.js';
import { APP } from './config.js';
import { applyBranding, brandHtml, initShell, pageMeta, setActiveRoute, stopStatusPolling } from './shell.js';
import { $, alertHtml, closeDrawer, closeModal, errorHtml, esc, icon, initDialogs, loadingHtml, state, toast } from './ui.js';
import * as dashboard from './pages/dashboard.js';
import * as live from './pages/live.js';
import * as vehicles from './pages/vehicles.js';
import * as drivers from './pages/drivers.js';
import * as trips from './pages/trips.js';
import * as fuel from './pages/fuel.js';
import * as expenses from './pages/expenses.js';
import * as maintenance from './pages/maintenance.js';
import * as reports from './pages/reports.js';
import * as settings from './pages/settings.js';
import * as gpsDevices from './pages/gps-devices.js';
import * as gpsConnect from './pages/gps-connect.js';
import * as gpsDevice from './pages/gps-device.js';
import * as vehicle from './pages/vehicle.js';
import * as driver from './pages/driver.js';
import * as documents from './pages/documents.js';
import * as profitability from './pages/profitability.js';
import * as routeHistory from './pages/history.js';
import * as geofences from './pages/geofences.js';
import * as alerts from './pages/alerts.js';
import { linkFromHash, showForgotPage, showLinkPage } from './account-links.js';

/** Route name → page module (each exports render(container, ctx) returning an optional cleanup function). */
const ROUTES = {
    dashboard, live, vehicles, drivers, trips, fuel, expenses, maintenance, reports, settings,
    'gps-devices': gpsDevices, 'gps-connect': gpsConnect, 'gps-device': gpsDevice,
    vehicle, driver, documents, profitability, history: routeHistory, geofences, alerts,
};

let cleanup = null;
let renderToken = 0;
let firstRoute = true;

async function refreshConfig() {
    state.config = { ...state.config, ...(await api('/api/config')) };
    applyBranding();
}

function showView(name) {
    $('#boot').hidden = true;
    $('#login-view').hidden = name !== 'login';
    $('#app-view').hidden = name !== 'app';
}

function stopPage() {
    if (typeof cleanup === 'function') {
        try {
            cleanup();
        } catch {
            // ignore errors from a page that is going away
        }
    }
    cleanup = null;
}

function parseHash() {
    const raw = window.location.hash.replace(/^#\/?/, '');
    const [name, query = ''] = raw.split('?');
    return { name: name || APP.defaultRoute, params: new URLSearchParams(query) };
}

async function route() {
    if (!state.user) return;
    const { name, params } = parseHash();
    const page = ROUTES[name];
    const pm = page && pageMeta(name);
    const needed = pm && (pm.perm || pm.parentMeta?.perm);
    if (!pm || (needed && !(state.user.permissions || []).includes(needed))) {
        if (pm) toast('You do not have access to that page.', 'warning');
        window.location.hash = `#/${APP.defaultRoute}`;
        return;
    }
    stopPage();
    closeModal();
    closeDrawer();
    const token = ++renderToken;
    const meta = setActiveRoute(name);
    const container = $('#page');
    container.dataset.route = name;
    container.innerHTML = loadingHtml();
    window.scrollTo(0, 0);
    if (!firstRoute) $('#page-title').focus({ preventScroll: true });
    firstRoute = false;
    try {
        const result = await page.render(container, { refreshConfig, params, meta });
        if (token !== renderToken) {
            if (typeof result === 'function') result(); // navigated away while loading
            return;
        }
        cleanup = result;
    } catch (err) {
        if (token === renderToken) {
            container.innerHTML = `<section class="card">${errorHtml(err.message)}</section>`;
            $('[data-retry]', container)?.addEventListener('click', route);
        }
    }
}

async function enterApp(user) {
    state.user = user;
    try {
        await refreshConfig();
    } catch {
        // keep defaults; pages show their own errors
    }
    initShell({ onLogout: logout });
    showView('app');
    if (!window.location.hash || window.location.hash === '#') window.location.hash = `#/${APP.defaultRoute}`;
    firstRoute = true;
    route();
}

// ---- Sign-in ---------------------------------------------------------------------------------

function loginMessage(message, tone = 'error') {
    const box = $('#login-message');
    box.innerHTML = message ? alertHtml(tone, esc(message)) : '';
}

function setFieldError(input, message) {
    const err = $(`#${input.name}-error`);
    input.setAttribute('aria-invalid', message ? 'true' : 'false');
    err.textContent = message || '';
    err.hidden = !message;
}

function showLogin(message, tone = 'error', username = '') {
    stopPage();
    stopStatusPolling();
    closeModal();
    closeDrawer();
    state.user = null;
    showView('login');
    loginMessage(message, tone);
    const form = $('#login-form');
    form.hidden = false;
    $('#link-panel').hidden = true;
    form.password.value = '';
    if (username) {
        form.username.value = username;
        form.password.focus();
    } else {
        form.username.focus();
    }
}

async function login(e) {
    e.preventDefault();
    const form = e.target;
    loginMessage('');
    const username = form.username.value.trim();
    const password = form.password.value;
    setFieldError(form.username, username ? '' : 'Enter your username.');
    setFieldError(form.password, password ? '' : 'Enter your password.');
    if (!username || !password) {
        (username ? form.password : form.username).focus();
        return;
    }
    const button = $('#login-submit');
    button.disabled = true;
    button.classList.add('is-loading');
    button.querySelector('span').textContent = 'Signing in…';
    try {
        const user = await api('/api/auth/login', { method: 'POST', form: { username, password } });
        form.password.value = '';
        await enterApp(user);
    } catch (err) {
        loginMessage(err.status === 401 ? 'Incorrect username or password.' : err.message);
        form.password.select();
    } finally {
        button.disabled = false;
        button.classList.remove('is-loading');
        button.querySelector('span').textContent = 'Sign in';
    }
}

async function logout() {
    try {
        await api('/api/auth/logout', { method: 'POST' });
    } catch {
        // the session is gone either way
    }
    window.location.hash = '';
    showLogin('You have been signed out.', 'info');
}

function initLogin() {
    $('#login-brand').innerHTML = brandHtml(false);
    $('#login-visual-brand').innerHTML = brandHtml(false);
    $('#login-copyright').textContent = APP.copyright;
    const form = $('#login-form');
    const toggle = $('#password-toggle');
    const paintToggle = (shown) => {
        toggle.innerHTML = icon(shown ? 'eye-off' : 'eye');
        toggle.setAttribute('aria-label', shown ? 'Hide password' : 'Show password');
        toggle.setAttribute('aria-pressed', String(shown));
    };
    paintToggle(false);
    toggle.addEventListener('click', () => {
        const shown = form.password.type === 'password';
        form.password.type = shown ? 'text' : 'password';
        paintToggle(shown);
        form.password.focus();
    });
    form.password.addEventListener('keyup', (e) => {
        $('#caps-hint').hidden = !(e.getModifierState && e.getModifierState('CapsLock'));
    });
    for (const input of [form.username, form.password]) {
        input.addEventListener('input', () => setFieldError(input, ''));
    }
    form.addEventListener('submit', login);
    $('#forgot-link').addEventListener('click', () => showForgotPage(showLogin));
}

async function boot() {
    initDialogs();
    initLogin();
    window.addEventListener('hashchange', route);
    onUnauthorized(() => {
        if (state.user) showLogin('Your session has ended. Please sign in again.', 'warning');
    });

    const link = linkFromHash();
    if (link) {
        // Invitation or reset link: handled before (and without) any existing session.
        showView('login');
        await showLinkPage(link, showLogin);
        return;
    }
    try {
        const user = await api('/api/auth/me');
        await enterApp(user);
    } catch (err) {
        if (err.status === 401) {
            showLogin();
        } else {
            showLogin(`Cannot reach ${APP.productName}: ${err.message}`);
            toast(err.message, 'error');
        }
    }
}

boot();
