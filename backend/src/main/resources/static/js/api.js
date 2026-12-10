// FleetPro API client: same-origin session cookie + CSRF header. No credentials are stored in the browser.

let unauthorizedHandler = () => {};

export function onUnauthorized(handler) {
    unauthorizedHandler = handler;
}

export class ApiError extends Error {
    constructor(status, message) {
        super(message);
        this.status = status;
    }
}

function readCookie(name) {
    const match = document.cookie.split('; ').find((c) => c.startsWith(name + '='));
    return match ? decodeURIComponent(match.substring(name.length + 1)) : null;
}

async function csrfToken(refresh = false) {
    if (refresh || !readCookie('XSRF-TOKEN')) {
        await fetch('/api/auth/csrf', { credentials: 'same-origin', headers: { Accept: 'application/json' } });
    }
    return readCookie('XSRF-TOKEN');
}

export function buildUrl(path, query) {
    const url = new URL(path, window.location.origin);
    if (query) {
        for (const [key, value] of Object.entries(query)) {
            if (value !== undefined && value !== null && value !== '') {
                url.searchParams.set(key, value);
            }
        }
    }
    return url.pathname + url.search;
}

const FALLBACK_MESSAGES = {
    400: 'The request was not valid.',
    401: 'Please sign in again.',
    403: 'You do not have permission for this action.',
    404: 'Not found.',
    409: 'This conflicts with existing data.',
    429: 'Too many attempts. Please wait and try again.',
    500: 'Server error. Please try again.',
    502: 'The GPS tracking service returned an error.',
    503: 'Service unavailable.',
    504: 'The GPS tracking service timed out.',
};

/**
 * Calls the API. Options: method, body (JSON), form (URL-encoded object), query (object).
 * Resolves with parsed JSON (or null for 204); rejects with ApiError carrying a user-facing message.
 */
export async function api(path, { method = 'GET', body, form, multipart, query, retried = false } = {}) {
    const headers = { Accept: 'application/json' };
    const init = { method, headers, credentials: 'same-origin' };
    if (method !== 'GET') {
        headers['X-XSRF-TOKEN'] = await csrfToken();
    }
    if (multipart) {
        // FormData with a file: the browser sets the multipart boundary itself.
        init.body = multipart;
    } else if (form) {
        headers['Content-Type'] = 'application/x-www-form-urlencoded';
        init.body = new URLSearchParams(form).toString();
    } else if (body !== undefined) {
        headers['Content-Type'] = 'application/json';
        init.body = JSON.stringify(body);
    }

    let response;
    try {
        response = await fetch(buildUrl(path, query), init);
    } catch {
        throw new ApiError(0, 'Cannot reach the FleetPro server. Check your connection and try again.');
    }

    // A rotated or missing CSRF token: fetch a fresh one and retry once.
    if (response.status === 403 && method !== 'GET' && !retried) {
        await csrfToken(true);
        return api(path, { method, body, form, multipart, query, retried: true });
    }

    let data = null;
    const type = response.headers.get('Content-Type') || '';
    if (response.status !== 204 && type.includes('application/json')) {
        try {
            data = await response.json();
        } catch {
            data = null;
        }
    }

    if (!response.ok) {
        const message = (data && data.message) || FALLBACK_MESSAGES[response.status] || `Request failed (${response.status}).`;
        if (response.status === 401 && path !== '/api/auth/login') {
            unauthorizedHandler();
        }
        throw new ApiError(response.status, message);
    }
    return data;
}

/** Triggers a browser download of a GET endpoint (e.g. CSV export); the session cookie authenticates it. */
export function download(path, query) {
    const a = document.createElement('a');
    a.href = buildUrl(path, query);
    a.download = '';
    document.body.appendChild(a);
    a.click();
    a.remove();
}
