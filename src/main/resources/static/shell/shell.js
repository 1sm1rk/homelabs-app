// The shell's only script: what HTML and htmx cannot express. Everything is
// delegated from the document, so swapped-in content needs no initialisation.
// Declarative hooks for micro frontends:
//   data-ui-open="id" / data-ui-close   open and close a <dialog>
//   data-ui-fold="key"                  show and hide the [data-ui-parent="key"] rows
//   data-trail [data-title]             breadcrumb, lifted into the topbar

const app = document.getElementById('sh-app');

function stored(key, fallback) {
  try { return window.localStorage.getItem(key) ?? fallback; } catch { return fallback; }
}

function store(key, value) {
  try { window.localStorage.setItem(key, value); } catch { /* preference only */ }
}

function applyTheme(choice) {
  if (choice === 'light' || choice === 'dark') document.documentElement.dataset.theme = choice;
  else delete document.documentElement.dataset.theme;
  document.querySelectorAll('[data-sh-theme]').forEach((item) => {
    item.setAttribute('aria-checked', String(item.dataset.shTheme === choice));
  });
}

function applyRail(mode) {
  app.dataset.rail = mode;
  document.getElementById('sh-rail-toggle').setAttribute('aria-expanded', String(mode !== 'collapsed'));
}

function markActive() {
  const section = window.location.pathname.split('/')[1] ?? '';
  document.querySelectorAll('[data-sh-route]').forEach((link) => {
    if (link.dataset.shRoute === section) link.setAttribute('aria-current', 'page');
    else link.removeAttribute('aria-current');
  });
}

function liftTrail() {
  const outlet = document.getElementById('sh-outlet');
  const target = document.getElementById('sh-trail');
  const trail = outlet.querySelector('[data-trail]');
  if (trail) {
    target.replaceChildren(trail);
    trail.hidden = false;
    document.title = trail.dataset.title ? `${trail.dataset.title} · homelabs` : 'homelabs';
  } else {
    target.replaceChildren();
    document.title = 'homelabs';
  }
}

function closeMenu() {
  document.getElementById('sh-person-menu').hidden = true;
  document.getElementById('sh-person-button').setAttribute('aria-expanded', 'false');
}

document.addEventListener('click', (event) => {
  const target = event.target;
  const menu = document.getElementById('sh-person-menu');
  if (target.closest('#sh-person-button')) {
    menu.hidden = !menu.hidden;
    document.getElementById('sh-person-button').setAttribute('aria-expanded', String(!menu.hidden));
    return;
  }
  if (!menu.contains(target)) closeMenu();

  const theme = target.closest('[data-sh-theme]');
  if (theme) {
    store('app.theme', theme.dataset.shTheme);
    applyTheme(theme.dataset.shTheme);
  }
  const locale = target.closest('[data-sh-locale]');
  if (locale) {
    document.cookie = `app.locale=${locale.dataset.shLocale}; path=/; max-age=31536000; samesite=lax`;
    window.location.reload();
  }
  if (target.closest('#sh-rail-toggle')) {
    const next = app.dataset.rail === 'collapsed' ? 'expanded' : 'collapsed';
    store('app.rail', next);
    applyRail(next);
  }

  const open = target.closest('[data-ui-open]');
  if (open) document.getElementById(open.dataset.uiOpen)?.showModal();
  if (target.closest('[data-ui-close]')) target.closest('dialog')?.close();
  const fold = target.closest('[data-ui-fold]');
  if (fold) {
    const expanded = fold.getAttribute('aria-expanded') !== 'false';
    fold.setAttribute('aria-expanded', String(!expanded));
    document.querySelectorAll(`[data-ui-parent="${CSS.escape(fold.dataset.uiFold)}"]`)
      .forEach((row) => row.classList.toggle('is-hidden', expanded));
  }
});

document.addEventListener('keydown', (event) => { if (event.key === 'Escape') closeMenu(); });

// Every write carries the CSRF token of the cookie; forms need no hidden field.
document.addEventListener('htmx:configRequest', (event) => {
  if (event.detail.verb === 'get') return;
  const cookie = document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='));
  if (cookie) event.detail.headers['X-XSRF-TOKEN'] = decodeURIComponent(cookie.slice('XSRF-TOKEN='.length));
});

document.addEventListener('htmx:afterSettle', (event) => {
  if (event.detail.target?.id === 'sh-outlet') liftTrail();
  markActive();
});
document.addEventListener('htmx:pushedIntoHistory', markActive);
document.addEventListener('htmx:sendError', () => { document.getElementById('sh-offline').hidden = false; });
document.addEventListener('htmx:beforeRequest', () => { document.getElementById('sh-offline').hidden = true; });

applyTheme(stored('app.theme', 'system'));
applyRail(stored('app.rail', 'expanded'));
markActive();
liftTrail();
