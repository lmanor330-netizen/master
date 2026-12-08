// FleetPro single-page app: session check, sign-in / sign-out and hash routing.
import { api, onUnauthorized } from './api.js';
import { $, $$, closeModal, errorHtml, initModal, label, loadingHtml, state, toast } from './ui.js';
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

const ROUTES = { dashboard, live, vehicles, drivers, trips, fuel, expenses, maintenance, reports, settings };

let cleanup = null;
let renderToken = 0;

async function refreshConfig() {
    state.config = await api('/api/config');
}

function showView(name) {
    $('#boot').hidden = true;
    $('#login-view').hidden = name !== 'login';
    $('#app-view').hidden = name !== 'app';
}

function showLogin(message) {
    stopPage();
    closeModal();
    state.user = null;
    showView('login');
    const error = $('#login-error');
    error.textContent = message || '';
    error.hidden = !message;
    $('#login-form').password.value = '';
    $('#login-form').username.focus();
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

async function route() {
    if (!state.user) return;
    const name = (window.location.hash.replace(/^#\/?/, '') || 'dashboard').split('?')[0];
    const page = ROUTES[name];
    if (!page) {
        window.location.hash = '#/dashboard';
        return;
    }
    stopPage();
    closeModal();
    const token = ++renderToken;
    $$('#nav a').forEach((a) => a.classList.toggle('active', a.dataset.route === name));
    $('#sidebar').classList.remove('open');
    $('#menu-toggle').setAttribute('aria-expanded', 'false');
    const [title, subtitle] = page.title;
    $('#page-title').textContent = title;
    $('#page-subtitle').textContent = subtitle;
    document.title = `${title} - FleetPro`;
    const container = $('#page');
    container.innerHTML = loadingHtml();
    try {
        const result = await page.render(container, { refreshConfig });
        if (token !== renderToken) {
            if (typeof result === 'function') result(); // navigated away while loading
            return;
        }
        cleanup = result;
    } catch (err) {
        if (token === renderToken) {
            container.innerHTML = `<div class="panel">${errorHtml(err.message)}</div>`;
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
    $('#user-name').textContent = user.fullName || user.username;
    $('#user-role').textContent = label(user.role);
    showView('app');
    if (!window.location.hash) window.location.hash = '#/dashboard';
    route();
}

async function login(e) {
    e.preventDefault();
    const form = e.target;
    const error = $('#login-error');
    error.hidden = true;
    const username = form.username.value.trim();
    const password = form.password.value;
    if (!username || !password) {
        error.textContent = 'Enter your username and password.';
        error.hidden = false;
        return;
    }
    const button = form.querySelector('button[type=submit]');
    button.disabled = true;
    button.textContent = 'Signing in…';
    try {
        const user = await api('/api/auth/login', { method: 'POST', form: { username, password } });
        form.password.value = '';
        await enterApp(user);
    } catch (err) {
        error.textContent = err.message;
        error.hidden = false;
    } finally {
        button.disabled = false;
        button.textContent = 'Sign in';
    }
}

async function logout() {
    try {
        await api('/api/auth/logout', { method: 'POST' });
    } catch {
        // the session is gone either way
    }
    window.location.hash = '';
    showLogin('You have been signed out.');
    $('#login-error').className = 'alert info';
}

async function boot() {
    initModal();
    $('#login-form').addEventListener('submit', (e) => {
        $('#login-error').className = 'alert error';
        login(e);
    });
    $('#logout').addEventListener('click', logout);
    $('#menu-toggle').addEventListener('click', () => {
        const open = $('#sidebar').classList.toggle('open');
        $('#menu-toggle').setAttribute('aria-expanded', String(open));
    });
    window.addEventListener('hashchange', route);
    onUnauthorized(() => {
        if (state.user) showLogin('Your session has ended. Please sign in again.');
    });

    try {
        const user = await api('/api/auth/me');
        await enterApp(user);
    } catch (err) {
        if (err.status === 401) {
            showLogin();
        } else {
            showView('login');
            $('#login-error').textContent = `Cannot reach FleetPro: ${err.message}`;
            $('#login-error').hidden = false;
            toast(err.message, 'error');
        }
    }
}

boot();

