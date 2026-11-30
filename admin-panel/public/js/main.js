import { h, mount, icon, toast, spinner, errorBox, field, input, busy } from './ui.js';
import * as api from './api.js';

const app = document.getElementById('app');
const ROUTES = [
  { id: 'dashboard', title: 'Dashboard', icon: 'dashboard', load: () => import('./pages/dashboard.js') },
  { id: 'users', title: 'Users', icon: 'users', load: () => import('./pages/users.js') },
  { id: 'keys', title: 'Redeem Keys', icon: 'key', load: () => import('./pages/keys.js') },
  { id: 'payments', title: 'Payments', icon: 'card', load: () => import('./pages/payments.js') },
  { id: 'contributions', title: 'Contributions', icon: 'heart', load: () => import('./pages/contributions.js') },
  { id: 'content', title: 'Content', icon: 'music', load: () => import('./pages/content.js') },
  { id: 'announcements', title: 'Announcements', icon: 'megaphone', load: () => import('./pages/announcements.js') },
  { id: 'settings', title: 'App Settings', icon: 'settings', load: () => import('./pages/settings.js') },
  { id: 'audit', title: 'Audit Log', icon: 'log', load: () => import('./pages/audit.js') },
];

const logo = () => h('img', { src: 'favicon.svg', width: 38, height: 38, alt: '' });
let me = null;
let navToken = 0;

function renderLogin(message) {
  const err = h('p', { class: 'err', role: 'alert' }, message || '');
  const email = input({ type: 'email', autocomplete: 'username', required: true, placeholder: 'admin@yourdomain.com' });
  const pass = input({ type: 'password', autocomplete: 'current-password', required: true, placeholder: 'Password' });
  const btn = h('button', { class: 'btn primary', type: 'submit' }, 'Sign in');
  const form = h('form', { class: 'login-card', onSubmit: busy(btn, async (e) => {
    e.preventDefault(); err.textContent = '';
    try {
      me = await api.login(email.value.trim(), pass.value);
      pass.value = '';
      renderShell();
    } catch (ex) { err.textContent = ex.message; }
  }) },
  h('div', { class: 'brand' }, logo(), h('div', null, 'Resonance Studio', h('small', null, 'Administrator console'))),
  field('Email', email), field('Password', pass), err, btn,
  h('p', { class: 'muted', style: { marginTop: '16px', fontSize: '12px', textAlign: 'center' } }, 'Access is limited to authorised administrators. Every action is logged.'));
  form.addEventListener('submit', (e) => e.preventDefault());
  mount(app, h('div', { class: 'login-wrap' }, form));
  email.focus();
}

function renderShell() {
  const sidebar = h('aside', { class: 'sidebar', id: 'sidebar' });
  const scrim = h('div', { class: 'scrim', hidden: true, onClick: () => closeNav() });
  const main = h('main', { class: 'main', id: 'main', tabindex: '-1' });
  const closeNav = () => { sidebar.classList.remove('open'); scrim.hidden = true; };
  const openNav = () => { sidebar.classList.add('open'); scrim.hidden = false; };

  const links = ROUTES.map((r) => h('a', { href: `#/${r.id}`, dataset: { route: r.id }, onClick: closeNav }, icon(r.icon), r.title));
  mount(sidebar,
    h('div', { class: 'brand' }, logo(), h('div', null, 'Resonance Studio', h('small', null, 'Admin console'))),
    h('nav', { class: 'nav', 'aria-label': 'Main' }, links),
    h('div', { class: 'grow' }),
    h('div', { class: 'me-box' }, h('div', { class: 'muted' }, 'Signed in as'), h('div', { class: 'email' }, me.email),
      h('button', { class: 'btn small', style: { marginTop: '10px', width: '100%' }, onClick: () => api.logout() }, icon('logout', 15), 'Sign out')),
    h('div', { class: 'credit' }, `API: ${api.API_BASE || window.location.origin}`, h('br'), 'Developed by Yogesh'));

  mount(app, h('div', { class: 'shell' }, sidebar, h('div', null,
    h('div', { class: 'topbar' }, h('button', { class: 'icon-btn', 'aria-label': 'Open menu', onClick: openNav }, icon('menu', 22)), h('strong', null, 'Resonance Admin')),
    main), scrim));

  const go = async () => {
    const id = (location.hash.match(/^#\/([a-z]+)/) || [])[1] || 'dashboard';
    const route = ROUTES.find((r) => r.id === id) || ROUTES[0];
    links.forEach((l) => { l.classList.toggle('active', l.dataset.route === route.id); l.toggleAttribute('aria-current', l.dataset.route === route.id); });
    document.title = `${route.title} · Resonance Admin`;
    const token = ++navToken;
    mount(main, spinner());
    try {
      const mod = await route.load();
      if (token !== navToken) return;
      const holder = h('div');
      mount(main, holder);
      await mod.default(holder, { me });
    } catch (e) {
      if (token === navToken) mount(main, errorBox(e, go));
    }
  };
  window.onhashchange = go;
  if (!location.hash) location.hash = '#/dashboard'; else go();
}

api.onSignedOut((reason) => {
  me = null; navToken += 1; window.onhashchange = null;
  renderLogin(reason === 'expired' ? 'Your session expired. Please sign in again.' : '');
});

window.addEventListener('unhandledrejection', (e) => { if (e.reason?.name === 'ApiError') { e.preventDefault(); toast(e.reason.message, 'bad'); } });

(async () => {
  if (api.hasSession()) {
    me = await api.restore();
    if (me) return renderShell();
  }
  renderLogin();
})();
