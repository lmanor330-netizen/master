// Connect GPS device wizard in three steps: 1 choose device, 2 connect and assign (details, registration on the
// GPS server, setup instructions), 3 verify. Registration is idempotent (request key), so retries never create duplicates.
// Supports #/gps-connect?vehicle=<id> (pre-select a vehicle) and ?type=TRACKER|ANDROID|IPHONE.
import { can } from '../crud.js';
import { api } from '../api.js';
import { GPS } from '../config.js';
import {
    $, $$, alertHtml, busy, esc, icon, label, loadingHtml, state, toast,
} from '../ui.js';
import { pageHead } from './common.js';
import {
    guideHtml, identifierProblem, issuesHtml, loadCatalog, pollConnection, positionHtml, stagesHtml, wireCopy,
} from './gps-common.js';

const STEPS = ['Choose device', 'Connect & assign', 'Verify'];
/** Internal screens (type, details, register, configure, verify) → visible step. */
const VISIBLE_STEP = [1, 2, 2, 2, 3];
const VEHICLE_TYPES = ['TRUCK', 'TRAILER', 'TANKER', 'VAN', 'PICKUP', 'CAR', 'BUS', 'OTHER'];
const FUEL_TYPES = ['DIESEL', 'PETROL', 'CNG', 'LPG', 'ELECTRIC', 'OTHER'];

const newKey = () => (crypto.randomUUID ? crypto.randomUUID() : `k-${Date.now()}-${Math.random().toString(36).slice(2)}`);

export async function render(container, { meta, params }) {
    if (!can('GPS_MANAGE')) {
        container.innerHTML = `${pageHead(meta)}${alertHtml('info', 'Your role cannot connect GPS devices. <a class="link" href="#/gps-devices">Back to GPS devices</a>')}`;
        return null;
    }
    const [catalog, vehicles] = await Promise.all([loadCatalog({ fresh: true }), api('/api/vehicles/options')]);
    const presetVehicle = Number(params.get('vehicle')) || null;
    const presetType = GPS.deviceTypes.some((t) => t.value === params.get('type')) ? params.get('type') : null;

    const wiz = {
        step: presetType ? 2 : 1,
        type: presetType,
        values: { vehicleMode: presetVehicle ? 'existing' : 'none', vehicleId: presetVehicle, vehicleType: 'TRUCK', fuelType: 'DIESEL' },
        requestKey: newKey(),
        device: null,
        detail: null,
    };
    let stopPolling = null;
    let destroyed = false;

    container.innerHTML = `${pageHead(meta, '<a class="btn btn-ghost" href="#/gps-devices">Cancel</a>')}
      <section class="card wizard">
        <ol class="wizard-steps" data-steps aria-label="Progress"></ol>
        <div class="wizard-body" data-body tabindex="-1"></div>
      </section>`;
    const body = $('[data-body]', container);
    wireCopy(body);

    function capabilityNote() {
        const c = catalog.capability;
        if (!c.configured) {
            return alertHtml('info', `The GPS server is not connected yet. The device is saved in FleetPro now and registered automatically once an
              administrator connects the GPS server in Settings.`);
        }
        if (c.canManageDevices === false) return alertHtml('warning', `<strong>Automatic registration is not possible.</strong> ${esc(c.message || '')}`);
        return '';
    }

    function renderSteps() {
        const visible = VISIBLE_STEP[wiz.step - 1];
        $('[data-steps]', container).innerHTML = STEPS.map((s, i) => {
            const n = i + 1;
            const cls = n < visible ? 'done' : n === visible ? 'current' : '';
            return `<li class="${cls}"${n === visible ? ' aria-current="step"' : ''}><span class="step-num">${n < visible ? icon('check', { size: 14 }) : n}</span><span class="step-label">${esc(s)}</span></li>`;
        }).join('');
    }

    function go(step) {
        if (stopPolling) {
            stopPolling();
            stopPolling = null;
        }
        wiz.step = step;
        renderSteps();
        [stepType, stepDetails, stepRegister, stepConfigure, stepVerify][step - 1]();
        body.focus({ preventScroll: true });
    }

    // ---- Step 1: type -----------------------------------------------------------------------

    function stepType() {
        body.innerHTML = `<h2 class="wizard-title">What are you connecting?</h2>
          <p class="muted">Choose the kind of device that will send the vehicle's location.</p>
          ${capabilityNote()}
          <div class="type-cards" role="radiogroup" aria-label="Device type">${GPS.deviceTypes.map((t) => `
            <button type="button" class="type-card${wiz.type === t.value ? ' selected' : ''}" role="radio" aria-checked="${wiz.type === t.value}" data-type="${t.value}">
              <span class="type-card-icon">${icon(t.icon, { size: 28 })}</span>
              <strong>${esc(t.label)}</strong><span>${esc(t.text)}</span>
            </button>`).join('')}</div>
          <div class="wizard-actions"><span class="grow"></span>
            <button type="button" class="btn btn-primary" data-next ${wiz.type ? '' : 'disabled'}>Continue${icon('chevron-right')}</button></div>`;
        $$('[data-type]', body).forEach((b) => b.addEventListener('click', () => {
            wiz.type = b.dataset.type;
            $$('[data-type]', body).forEach((x) => {
                x.classList.toggle('selected', x === b);
                x.setAttribute('aria-checked', String(x === b));
            });
            $('[data-next]', body).disabled = false;
        }));
        $('[data-next]', body).addEventListener('click', () => go(2));
    }

    // ---- Step 2: details --------------------------------------------------------------------

    function stepDetails() {
        const v = wiz.values;
        const tracker = wiz.type === 'TRACKER';
        const manufacturer = catalog.manufacturers.find((m) => m.name === v.manufacturer);
        const free = vehicles.filter((x) => x.status !== 'INACTIVE');
        body.innerHTML = `<h2 class="wizard-title">${tracker ? 'Tracker details' : 'Phone details'}</h2>
          <p class="muted">${tracker ? 'You find the IMEI on the label of the tracker or on its box.'
            : 'Install the free Traccar Client app on the phone first and open it: the <strong>Device identifier</strong> is shown at the top of the app.'}</p>
          <form data-details novalidate>
            <div class="form-grid">
              <label><span class="label">Device name <span class="req">*</span></span>
                <input name="name" required maxlength="100" value="${esc(v.name || '')}" placeholder="${tracker ? 'e.g. Truck 12 tracker' : "e.g. Ravi's phone"}"></label>
              <label><span class="label">${tracker ? 'IMEI / device identifier' : 'Device identifier (from Traccar Client)'} <span class="req">*</span></span>
                <input name="uniqueId" required maxlength="64" inputmode="${tracker ? 'numeric' : 'text'}" autocomplete="off" spellcheck="false" value="${esc(v.uniqueId || '')}">
                <span class="hint">${tracker ? 'Usually 15 digits. It identifies this tracker on the GPS server.' : 'Copy it exactly, including any leading zeros.'}</span></label>
              ${tracker ? `
              <label><span class="label">Manufacturer</span><select name="manufacturer">
                  <option value="">— Other / not listed —</option>
                  ${catalog.manufacturers.map((m) => `<option${m.name === v.manufacturer ? ' selected' : ''}>${esc(m.name)}</option>`).join('')}</select></label>
              <label><span class="label">Model</span><input name="model" maxlength="60" list="gps-models" value="${esc(v.model || '')}">
                <datalist id="gps-models">${(manufacturer?.models || []).map((m) => `<option value="${esc(m)}">`).join('')}</datalist></label>
              <p class="full hint" data-auto-protocol>${manufacturer ? `Protocol and port are chosen automatically for ${esc(manufacturer.name)}.` : 'Choose the manufacturer and FleetPro picks the protocol and port for you.'}</p>
              <details class="full advanced"${v.protocol && v.protocol !== manufacturer?.protocol || v.simNumber || v.installationDate ? ' open' : ''}><summary>More options (optional)</summary><div class="form-grid">
              <label class="full"><span class="label">Protocol (port on the GPS server)</span><select name="protocol">
                  <option value="">— Choose from the tracker's manual —</option>
                  ${catalog.protocols.map((p) => `<option value="${esc(p.protocol)}"${p.protocol === (v.protocol || manufacturer?.protocol) ? ' selected' : ''}>${esc(p.protocol)} · port ${p.port}</option>`).join('')}</select>
                <span class="hint" data-protocol-hint>${manufacturer ? `${esc(manufacturer.name)} trackers use the ${esc(manufacturer.protocol)} protocol on the GPS server.` : 'Pick the manufacturer to fill this in, or check the tracker manual.'}</span></label>
              <label><span class="label">SIM mobile number</span><input name="simNumber" type="tel" maxlength="30" value="${esc(v.simNumber || '')}"><span class="hint">Optional. The SIM card inside the tracker.</span></label>
              <label><span class="label">Installation date</span><input name="installationDate" type="date" value="${esc(v.installationDate || '')}"></label>
              </div></details>`
            : `<label><span class="label">Phone model</span><input name="model" maxlength="60" value="${esc(v.model || '')}" placeholder="Optional"></label>`}
              <div class="form-section">Vehicle</div>
              <fieldset class="full radio-row" aria-label="Vehicle">
                <label class="check"><input type="radio" name="vehicleMode" value="existing"${v.vehicleMode === 'existing' ? ' checked' : ''}> Existing vehicle</label>
                ${can('FLEET_EDIT') ? `<label class="check"><input type="radio" name="vehicleMode" value="new"${v.vehicleMode === 'new' ? ' checked' : ''}> Add a new vehicle</label>` : ''}
                <label class="check"><input type="radio" name="vehicleMode" value="none"${v.vehicleMode === 'none' ? ' checked' : ''}> Link later</label>
              </fieldset>
              <div class="full form-grid nested" data-mode="existing">
                <label class="full"><span class="label">Vehicle <span class="req">*</span></span><select name="vehicleId">
                  <option value="">— Select —</option>
                  ${free.map((x) => `<option value="${x.id}"${x.id === v.vehicleId ? ' selected' : ''}>${esc(x.registrationNumber)}${x.name ? ` (${esc(x.name)})` : ''}${x.gpsDeviceId ? ` — has ${esc(x.gpsDeviceName)}` : ''}</option>`).join('')}</select></label>
                <label class="check full" data-replace hidden><input type="checkbox" name="replaceExisting"${v.replaceExisting ? ' checked' : ''}> Replace the vehicle's current GPS device
                  <span class="hint">The old device stays in FleetPro, unlinked, with its history.</span></label>
              </div>
              <div class="full form-grid nested" data-mode="new">
                <label><span class="label">Registration number <span class="req">*</span></span><input name="registrationNumber" maxlength="30" value="${esc(v.registrationNumber || '')}"></label>
                <label><span class="label">Vehicle name</span><input name="vehicleName" maxlength="100" value="${esc(v.vehicleName || '')}" placeholder="Optional"></label>
                <label><span class="label">Type</span><select name="vehicleType">${VEHICLE_TYPES.map((t) => `<option value="${t}"${t === v.vehicleType ? ' selected' : ''}>${esc(label(t))}</option>`).join('')}</select></label>
                <label><span class="label">Fuel</span><select name="fuelType">${FUEL_TYPES.map((t) => `<option value="${t}"${t === v.fuelType ? ' selected' : ''}>${esc(label(t))}</option>`).join('')}</select></label>
              </div>
              <details class="full advanced"${v.description ? ' open' : ''}><summary>Add a note (optional)</summary>
                <label class="full"><span class="label">Description</span><textarea name="description" maxlength="1000" placeholder="e.g. where it is installed">${esc(v.description || '')}</textarea></label></details>
            </div>
            <div data-error></div>
            <div class="wizard-actions">
              <button type="button" class="btn" data-back>${icon('chevron-left')}Back</button><span class="grow"></span>
              <button type="submit" class="btn btn-primary">${icon('radio-tower')}Register device</button>
            </div>
          </form>`;
        const form = $('[data-details]', body);
        const syncMode = () => {
            const mode = form.vehicleMode.value;
            $$('[data-mode]', form).forEach((el) => { el.hidden = el.dataset.mode !== mode; });
            const chosen = vehicles.find((x) => x.id === Number(form.vehicleId.value));
            $('[data-replace]', form).hidden = !(mode === 'existing' && chosen?.gpsDeviceId);
        };
        form.addEventListener('change', (e) => {
            if (e.target.name === 'manufacturer') {
                const m = catalog.manufacturers.find((x) => x.name === e.target.value);
                $('#gps-models', form).innerHTML = (m?.models || []).map((x) => `<option value="${esc(x)}">`).join('');
                if (m) form.protocol.value = m.protocol;
                $('[data-protocol-hint]', form).textContent = m ? `${m.name} trackers use the ${m.protocol} protocol on the GPS server.`
                    : 'Check the tracker manual for the Traccar protocol.';
                $('[data-auto-protocol]', form).textContent = m ? `Protocol and port are chosen automatically for ${m.name}.`
                    : 'Choose the manufacturer and FleetPro picks the protocol and port for you, or set it under More options.';
            }
            syncMode();
        });
        syncMode();
        $('[data-back]', form).addEventListener('click', () => {
            Object.assign(wiz.values, read(form));
            go(1);
        });
        form.addEventListener('input', (e) => e.target.removeAttribute('aria-invalid'));
        form.addEventListener('submit', (e) => {
            e.preventDefault();
            const values = read(form);
            Object.assign(wiz.values, values);
            const problem = validate(values);
            if (problem) {
                $('[data-error]', form).innerHTML = alertHtml('error', esc(problem.message));
                const field = form.elements[problem.field];
                if (field) {
                    field.setAttribute('aria-invalid', 'true');
                    field.focus();
                }
                return;
            }
            go(3);
        });
    }

    function read(form) {
        const get = (n) => (form.elements[n] ? form.elements[n].value.trim() : '');
        return {
            name: get('name'), uniqueId: get('uniqueId'), manufacturer: get('manufacturer'), model: get('model'),
            protocol: get('protocol'), simNumber: get('simNumber'), installationDate: get('installationDate'),
            description: get('description'), vehicleMode: form.vehicleMode.value, vehicleId: Number(get('vehicleId')) || null,
            replaceExisting: Boolean(form.replaceExisting?.checked), registrationNumber: get('registrationNumber'),
            vehicleName: get('vehicleName'), vehicleType: get('vehicleType'), fuelType: get('fuelType'),
        };
    }

    function validate(v) {
        if (!v.name) return { field: 'name', message: 'Enter a name for the device.' };
        const idProblem = identifierProblem(wiz.type, v.uniqueId);
        if (idProblem) return { field: 'uniqueId', message: idProblem };
        if (v.vehicleMode === 'existing') {
            if (!v.vehicleId) return { field: 'vehicleId', message: 'Choose the vehicle, or select "Link later".' };
            const chosen = vehicles.find((x) => x.id === v.vehicleId);
            if (chosen?.gpsDeviceId && !v.replaceExisting) {
                return { field: 'replaceExisting', message: `${chosen.registrationNumber} already has ${chosen.gpsDeviceName}. Tick "Replace" or choose another vehicle.` };
            }
        }
        if (v.vehicleMode === 'new' && !v.registrationNumber) return { field: 'registrationNumber', message: 'Enter the registration number of the new vehicle.' };
        return null;
    }

    // ---- Step 3: registration ---------------------------------------------------------------

    function requestBody() {
        const v = wiz.values;
        const blank = (x) => (x ? x : null);
        return {
            requestKey: wiz.requestKey,
            deviceType: wiz.type,
            name: v.name,
            uniqueId: wiz.type === 'TRACKER' ? v.uniqueId.replace(/[\s-]/g, '') : v.uniqueId,
            manufacturer: wiz.type === 'TRACKER' ? blank(v.manufacturer) : null,
            model: blank(v.model),
            protocol: wiz.type === 'TRACKER' ? blank(v.protocol) : null,
            simNumber: wiz.type === 'TRACKER' ? blank(v.simNumber) : null,
            installationDate: wiz.type === 'TRACKER' ? blank(v.installationDate) : null,
            description: blank(v.description),
            vehicleId: v.vehicleMode === 'existing' ? v.vehicleId : null,
            replaceExisting: v.vehicleMode === 'existing' && v.replaceExisting,
            newVehicle: v.vehicleMode === 'new' ? {
                registrationNumber: v.registrationNumber, name: blank(v.vehicleName), vehicleType: v.vehicleType, fuelType: v.fuelType,
            } : null,
        };
    }

    async function stepRegister() {
        body.innerHTML = `<h2 class="wizard-title">Registering the device</h2>
          <div data-reg>${loadingHtml('Saving the device and registering it on the GPS server…')}</div>`;
        const box = $('[data-reg]', body);
        try {
            wiz.device = wiz.device?.registrationStatus === 'PENDING'
                ? await api(`/api/gps-devices/${wiz.device.id}/register`, { method: 'POST' })
                : await api('/api/gps-devices', { method: 'POST', body: requestBody() });
        } catch (err) {
            if (destroyed) return;
            const conflict = err.status === 409;
            box.innerHTML = `${alertHtml('error', `<strong>${conflict ? 'This device is already registered.' : 'The device could not be saved.'}</strong> ${esc(err.message)}`)}
              <div class="wizard-actions"><button type="button" class="btn" data-back>${icon('chevron-left')}Change details</button><span class="grow"></span>
                ${conflict ? '<a class="btn" href="#/gps-devices">Open GPS devices</a>' : `<button type="button" class="btn btn-primary" data-retry>${icon('refresh-cw')}Try again</button>`}</div>`;
            $('[data-back]', box).addEventListener('click', () => go(2));
            $('[data-retry]', box)?.addEventListener('click', () => go(3));
            return;
        }
        if (destroyed) return;
        if (wiz.device.registrationStatus === 'REGISTERED') {
            toast('Device registered on the GPS server', 'success');
            go(4);
            return;
        }
        // Saved in FleetPro, but the GPS server registration failed: explain and offer retry or finish later.
        box.innerHTML = `${alertHtml('warning', `<strong>Saved in FleetPro, but not registered on the GPS server yet.</strong>
              ${esc(wiz.device.registrationError || '')}`)}
          <p class="muted">Nothing is lost: you can retry now, or later from the device's page. Retrying never creates a duplicate.</p>
          <div class="wizard-actions">
            <a class="btn" href="#/gps-device?id=${wiz.device.id}">Finish later</a><span class="grow"></span>
            <button type="button" class="btn btn-primary" data-retry>${icon('refresh-cw')}Retry registration</button></div>`;
        $('[data-retry]', box).addEventListener('click', () => go(3));
    }

    // ---- Step 4: configuration --------------------------------------------------------------

    async function stepConfigure() {
        body.innerHTML = loadingHtml('Preparing the setup instructions…');
        try {
            wiz.detail = await api(`/api/gps-devices/${wiz.device.id}`);
        } catch (err) {
            body.innerHTML = alertHtml('error', esc(err.message));
            return;
        }
        if (destroyed) return;
        const g = wiz.detail.guide;
        const phone = wiz.type !== 'TRACKER';
        body.innerHTML = `${alertHtml('success', `<strong>${esc(wiz.values.name)} is registered.</strong> Now point it at the GPS server.`)}
          <h2 class="wizard-title">${phone ? 'Set up Traccar Client on the phone' : 'Configure the tracker'}</h2>
          <p class="muted">${phone ? 'Enter these values in the Traccar Client app exactly as shown. Use the copy buttons to avoid typing mistakes.'
            : 'The tracker must send its data to the GPS server host and port below. Set them with the configuration method in the tracker manual (FleetPro does not guess SMS commands). The tracker also needs a SIM with mobile data and the correct APN, and permanent power.'}</p>
          ${guideHtml(g)}
          <div class="wizard-actions">
            <a class="btn" href="#/gps-device?id=${wiz.device.id}">Finish later</a><span class="grow"></span>
            <button type="button" class="btn btn-primary" data-next>${phone ? "I've started the app" : "I've configured the tracker"}${icon('chevron-right')}</button></div>`;
        $('[data-next]', body).addEventListener('click', () => go(5));
    }

    // ---- Step 5: verification ---------------------------------------------------------------

    function stepVerify() {
        body.innerHTML = `<h2 class="wizard-title">Waiting for the device</h2>
          <p class="muted">FleetPro checks every few seconds. ${wiz.type === 'TRACKER' ? 'A tracker needs a clear view of the sky for its first GPS fix: this can take a few minutes after power-on.'
            : 'Keep the app open with tracking started and step outside if the phone has no GPS fix.'}</p>
          <div data-check>${loadingHtml('Checking the connection…')}</div>
          <div class="wizard-actions" data-verify-actions>
            <button type="button" class="btn" data-back>${icon('chevron-left')}Setup instructions</button><span class="grow"></span>
            <button type="button" class="btn" data-retry-check>${icon('refresh-cw')}Retry connection</button>
            <a class="btn" href="#/gps-device?id=${wiz.device.id}">Finish later</a>
          </div>`;
        $('[data-back]', body).addEventListener('click', () => go(4));
        $('[data-retry-check]', body).addEventListener('click', () => go(5));
        const box = $('[data-check]', body);
        stopPolling = pollConnection(wiz.device.id, (check) => {
            const success = check.connected && check.latestPosition && !check.positionStale;
            box.innerHTML = `${success ? alertHtml('success', `<strong>Connected.</strong> ${esc(wiz.values.name)} is sending valid GPS positions.`) : ''}
              ${stagesHtml(check)}${positionHtml(check)}${success ? '' : issuesHtml(check.issues)}`;
            if (success) {
                if (stopPolling) stopPolling();
                stopPolling = null;
                $('[data-verify-actions]', body).innerHTML = `<button type="button" class="btn" data-another>${icon('plus')}Connect another device</button><span class="grow"></span>
                  <a class="btn" href="#/live">${icon('map')}Open Live Tracking</a>
                  <a class="btn btn-primary" href="#/gps-device?id=${wiz.device.id}">${icon('check')}Finish</a>`;
                $('[data-another]', body).addEventListener('click', () => {
                    window.location.hash = `#/gps-connect?type=${wiz.type}&n=${Date.now()}`;
                });
                toast('GPS device connected', 'success');
            }
        }, (err) => {
            box.innerHTML = alertHtml('error', `Could not check the connection: ${esc(err.message)}. Retrying…`);
        });
    }

    go(wiz.step);
    return () => {
        destroyed = true;
        if (stopPolling) stopPolling();
    };
}
