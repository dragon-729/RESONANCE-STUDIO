import { h, mount, field, input, toggle, toast, spinner, errorBox, busy } from '../ui.js';
import { get, put } from '../api.js';

const FEATURES = [['mixer', 'Audio mixer'], ['journeys', 'Guided journeys'], ['insights', 'Insights & analytics'], ['contributions', 'Support the developer'], ['redeem', 'Redeem premium keys'], ['downloads', 'Offline downloads']];
const BANDS = ['delta', 'theta', 'alpha', 'beta', 'gamma'];

export default async function render(root) {
  const holder = h('div');
  async function load() {
    mount(holder, spinner());
    let s;
    try { s = await get('/v1/admin/settings'); } catch (e) { mount(holder, errorBox(e, load)); return; }
    const maint = toggle(s.maintenance);
    const msg = h('textarea', { maxlength: 500 }); msg.value = s.maintenanceMessage;
    const minVer = input({ type: 'number', min: 0, value: s.minAppVersionCode });
    const feat = Object.fromEntries(FEATURES.map(([k]) => [k, toggle(s.features[k])]));
    const bands = Object.fromEntries(BANDS.map((b) => [b, h('input', { type: 'checkbox', checked: s.freeLimits.freeBands.includes(b) })]));
    const maxPresets = input({ type: 'number', min: 0, max: 1000, value: s.freeLimits.maxCustomPresets });
    const freePrec = input({ type: 'number', min: 0.01, step: '0.01', value: s.freeLimits.freePrecisionHz });
    const premPrec = input({ type: 'number', min: 0.001, step: '0.001', value: s.freeLimits.premiumPrecisionHz });
    const lim = { mixerPremiumOnly: toggle(s.freeLimits.mixerPremiumOnly), customJourneysPremiumOnly: toggle(s.freeLimits.customJourneysPremiumOnly), advancedInsightsPremiumOnly: toggle(s.freeLimits.advancedInsightsPremiumOnly) };
    const save = h('button', { class: 'btn primary' }, 'Save settings');
    const row = (label, el, sub) => h('div', { class: 'toggle-row' }, h('div', null, h('strong', null, label), sub ? h('div', { class: 'hint' }, sub) : null), el);
    const on = (t) => t.querySelector('input').checked;

    save.addEventListener('click', busy(save, async () => {
      const freeBands = BANDS.filter((b) => bands[b].checked);
      const body = {
        maintenance: on(maint), maintenanceMessage: msg.value, minAppVersionCode: Math.max(0, Math.round(Number(minVer.value) || 0)),
        features: Object.fromEntries(FEATURES.map(([k]) => [k, on(feat[k])])),
        freeLimits: { freeBands, maxCustomPresets: Math.max(0, Math.round(Number(maxPresets.value) || 0)), freePrecisionHz: Number(freePrec.value), premiumPrecisionHz: Number(premPrec.value),
          mixerPremiumOnly: on(lim.mixerPremiumOnly), customJourneysPremiumOnly: on(lim.customJourneysPremiumOnly), advancedInsightsPremiumOnly: on(lim.advancedInsightsPremiumOnly) },
      };
      if (body.maintenance && !window.confirm('Maintenance mode blocks every non-admin user in the app. Turn it on?')) return;
      try { await put('/v1/admin/settings', body); toast('Settings saved'); await load(); } catch (e) { toast(e.message, 'bad'); }
    }));

    mount(holder, h('div', { class: 'grid', style: { gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))', alignItems: 'start' } },
      h('div', { class: 'card' }, h('h3', null, 'Availability'),
        row('Maintenance mode', maint, 'Blocks all non-admin API access and shows the message in the app'), field('Maintenance message', msg),
        field('Minimum supported app version (versionCode)', minVer, 'Older app versions are asked to update')),
      h('div', { class: 'card' }, h('h3', null, 'Features'), FEATURES.map(([k, label]) => row(label, feat[k]))),
      h('div', { class: 'card' }, h('h3', null, 'Free user limits'),
        h('div', { class: 'field' }, h('span', { class: 'field-label' }, 'Frequency bands included for free users'),
          h('div', { class: 'chips' }, BANDS.map((b) => h('label', { class: 'chip' }, bands[b], b[0].toUpperCase() + b.slice(1))))),
        h('div', { class: 'form-grid' }, field('Max custom presets (free)', maxPresets), field('Free precision (Hz)', freePrec), field('Premium precision (Hz)', premPrec))),
      h('div', { class: 'card' }, h('h3', null, 'Premium feature configuration'),
        row('Audio mixer is premium only', lim.mixerPremiumOnly), row('Custom journeys are premium only', lim.customJourneysPremiumOnly), row('Advanced insights are premium only', lim.advancedInsightsPremiumOnly))),
      h('div', { style: { marginTop: '18px' } }, save));
  }
  mount(root, h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'App settings'), h('p', null, 'Remote configuration enforced by the backend'))), holder);
  await load();
}
