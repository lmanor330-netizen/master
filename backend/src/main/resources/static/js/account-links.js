// Signed-out account pages shown in the sign-in panel: accept an invitation, reset a password through a link, and
// "forgot password". The token from the link is sent in a request body and removed from the address bar at once.
import { api } from './api.js';
import { $, alertHtml, esc, icon } from './ui.js';
import { brandHtml } from './shell.js';

const MIN_PASSWORD = 10;

/** Returns the token when the address is an invitation or reset link (#/invite?token=… or #/reset?token=…). */
export function linkFromHash() {
    const m = window.location.hash.match(/^#\/(invite|reset)\?(.*)$/);
    if (!m) return null;
    const token = new URLSearchParams(m[2]).get('token');
    return token ? { kind: m[1], token } : null;
}

function showPanel(html) {
    $('#login-form').hidden = true;
    const panel = $('#link-panel');
    panel.hidden = false;
    panel.innerHTML = `<div>${brandHtml(false)}</div>${html}`;
    return panel;
}

function backToSignIn(onDone, message, tone, username) {
    $('#link-panel').hidden = true;
    $('#link-panel').innerHTML = '';
    $('#login-form').hidden = false;
    onDone(message, tone, username);
}

/** Invitation or reset link. {@code onDone(message, tone, username)} returns to the sign-in form. */
export async function showLinkPage({ token }, onDone) {
    // Keep the token out of the address bar, history and any screenshot from here on.
    history.replaceState(null, '', window.location.pathname);
    let info;
    try {
        info = await api('/api/auth/link/inspect', { method: 'POST', body: { token } });
    } catch (err) {
        const panel = showPanel(`<div><h1>Link not valid</h1><p class="lead">${esc(err.status === 404 ? err.message : `Could not check the link: ${err.message}`)}</p></div>
            <button type="button" class="btn btn-primary btn-block" data-back>Go to sign in</button>`);
        $('[data-back]', panel).addEventListener('click', () => backToSignIn(onDone));
        return;
    }
    const invite = info.purpose === 'INVITE';
    const panel = showPanel(`
        <div><h1>${invite ? 'Welcome to FleetPro' : 'Choose a new password'}</h1>
          <p class="lead">${invite
        ? `You are invited to <strong>${esc(info.organizationName || 'FleetPro')}</strong>. Choose a password to activate your account.`
        : `For the user <strong>${esc(info.username)}</strong>${info.organizationName ? ` at ${esc(info.organizationName)}` : ''}.`}</p></div>
        <div data-msg aria-live="polite"></div>
        <form class="login-form-fields" novalidate>
          <label class="field"><span>Username</span><input class="input" name="username" autocomplete="username" value="${esc(info.username)}" readonly></label>
          ${invite ? `<label class="field"><span>Your name</span><input class="input" name="fullName" maxlength="150" autocomplete="name" value="${esc(info.fullName || '')}"></label>` : ''}
          <label class="field"><span>New password</span><input class="input" name="password" type="password" autocomplete="new-password" required minlength="${MIN_PASSWORD}">
            <span class="hint">At least ${MIN_PASSWORD} characters. A short sentence is easy to remember.</span></label>
          <label class="field"><span>Repeat password</span><input class="input" name="confirm" type="password" autocomplete="new-password" required></label>
          <button type="submit" class="btn btn-primary btn-block">${icon(invite ? 'user-check' : 'key')}<span>${invite ? 'Activate account' : 'Set password'}</span></button>
        </form>
        <button type="button" class="btn btn-link forgot-link" data-back>Back to sign in</button>`);
    $('[data-back]', panel).addEventListener('click', () => backToSignIn(onDone));
    const form = $('form', panel);
    form.password.focus();
    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        const msg = $('[data-msg]', panel);
        if (form.password.value.length < MIN_PASSWORD) {
            msg.innerHTML = alertHtml('error', `The password needs at least ${MIN_PASSWORD} characters.`);
            form.password.focus();
            return;
        }
        if (form.password.value !== form.confirm.value) {
            msg.innerHTML = alertHtml('error', 'The two passwords are different.');
            form.confirm.focus();
            return;
        }
        const button = $('button[type=submit]', form);
        button.disabled = true;
        try {
            const result = await api('/api/auth/link/complete', {
                method: 'POST',
                body: { token, password: form.password.value, fullName: form.fullName?.value || null },
            });
            backToSignIn(onDone, invite ? 'Your account is active. Sign in with your new password.'
                : 'Your password was changed. Sign in with the new password.', 'success', result.username);
        } catch (err) {
            msg.innerHTML = alertHtml('error', esc(err.message));
            button.disabled = false;
        }
    });
}

/** "Forgot password": emails a link when this installation can send email; otherwise explains what to do. */
export async function showForgotPage(onDone) {
    let available = false;
    try {
        available = (await api('/api/auth/forgot')).available;
    } catch {
        // treat as unavailable
    }
    const panel = showPanel(available ? `
        <div><h1>Reset your password</h1><p class="lead">Enter your username or email. If it matches an account with an email address, a link to choose a new password is sent there. The link works once, for one hour.</p></div>
        <div data-msg aria-live="polite"></div>
        <form class="login-form-fields" novalidate>
          <label class="field"><span>Username or email</span><input class="input" name="username" autocomplete="username" required maxlength="150"></label>
          <button type="submit" class="btn btn-primary btn-block">${icon('mail')}<span>Send reset link</span></button>
        </form>
        <button type="button" class="btn btn-link forgot-link" data-back>Back to sign in</button>`
        : `<div><h1>Reset your password</h1><p class="lead">Ask your company's FleetPro administrator for a password reset link: Settings → Users → <em>Reset link</em>. The link works once and lets you choose a new password.</p></div>
        <button type="button" class="btn btn-primary btn-block" data-back>Back to sign in</button>`);
    $('[data-back]', panel).addEventListener('click', () => backToSignIn(onDone));
    const form = $('form', panel);
    if (!form) return;
    form.username.focus();
    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        const value = form.username.value.trim();
        if (!value) {
            form.username.focus();
            return;
        }
        $('button[type=submit]', form).disabled = true;
        try {
            await api('/api/auth/forgot', { method: 'POST', body: { username: value } });
        } catch {
            // same answer either way
        }
        backToSignIn(onDone, 'If the account exists and has an email address, a reset link is on its way. Check your inbox.', 'info');
    });
}
