// The shell's only script: what HTML and htmx cannot express. Everything is
// delegated from the document, so swapped-in content needs no initialisation.
// Declarative hooks for micro frontends:
//   data-ui-open="id" / data-ui-close   open and close a <dialog>
//   data-ui-menu="id"                   open and close a .ui-menu
//   data-ui-fold="key"                  show and hide the [data-ui-parent="key"] rows
//   data-trail [data-title]             breadcrumb, lifted into the topbar
//   data-ui-filter="#id"                on an input: hide [data-ui-text] entries in #id
//   data-ui-hide-done="#id"             on a checkbox: unchecked hides [data-ui-done] in #id
//   data-ui-drag="url" / data-ui-drop="value"  drag a card into a lane; posts status=value
//   data-ui-autoopen                    a <dialog> that opens as soon as it is swapped in

const app = document.getElementById('sh-app');

function stored(key, fallback) {
  try { return window.localStorage.getItem(key) ?? fallback; } catch { return fallback; }
}

function store(key, value) {
  try { window.localStorage.setItem(key, value); } catch { /* preference only */ }
}

function applyTheme(choice) {
  // Dark is the default; "system" follows the device.
  document.documentElement.dataset.theme = choice;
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

function closeMenus(except) {
  document.querySelectorAll('[data-ui-menu]').forEach((button) => {
    if (button === except) return;
    document.getElementById(button.dataset.uiMenu).hidden = true;
    button.setAttribute('aria-expanded', 'false');
  });
}

document.addEventListener('click', (event) => {
  const target = event.target;
  const opener = target.closest('[data-ui-menu]');
  if (opener) {
    closeMenus(opener);
    const menu = document.getElementById(opener.dataset.uiMenu);
    menu.hidden = !menu.hidden;
    opener.setAttribute('aria-expanded', String(!menu.hidden));
    return;
  }
  // A menu stays open while used, but not underneath a dialog it opened.
  if (!target.closest('.ui-menu') || target.closest('[data-ui-open]')) closeMenus();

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
      .forEach((row) => row.classList.toggle('is-folded', expanded));
  }
});

document.addEventListener('keydown', (event) => { if (event.key === 'Escape') closeMenus(); });

// Search and "show done" work on what is on the page.
function refine() {
  const hidden = new Set();
  document.querySelectorAll('[data-ui-hide-done]').forEach((box) => {
    box.checked = stored('app.showDone', 'true') === 'true';
    if (!box.checked) document.querySelectorAll(`${box.dataset.uiHideDone} [data-ui-done]`).forEach((e) => hidden.add(e));
  });
  document.querySelectorAll('[data-ui-filter]').forEach((input) => {
    const needle = input.value.trim().toLowerCase();
    if (needle) {
      document.querySelectorAll(`${input.dataset.uiFilter} [data-ui-text]`)
        .forEach((e) => { if (!e.dataset.uiText.toLowerCase().includes(needle)) hidden.add(e); });
    }
  });
  document.querySelectorAll('[data-ui-text]').forEach((e) => e.classList.toggle('is-hidden', hidden.has(e)));
}
document.addEventListener('input', (event) => { if (event.target.matches('[data-ui-filter]')) refine(); });
document.addEventListener('change', (event) => {
  if (!event.target.matches('[data-ui-hide-done]')) return;
  store('app.showDone', String(event.target.checked));
  refine();
});

// Boards: dropping a card into another lane posts the lane's value.
let dragged = null;
const endDrag = () => {
  dragged?.classList.remove('is-dragging');
  document.querySelectorAll('.ui-lane.is-over').forEach((lane) => lane.classList.remove('is-over'));
};
document.addEventListener('dragstart', (event) => {
  dragged = event.target.closest?.('[data-ui-drag]') ?? null;
  if (!dragged) return;
  dragged.classList.add('is-dragging');
  event.dataTransfer.setData('text/plain', dragged.dataset.uiDrag);
});
document.addEventListener('dragend', () => { endDrag(); dragged = null; });
document.addEventListener('dragover', (event) => {
  const lane = event.target.closest?.('[data-ui-drop]');
  if (!lane || !dragged) return;
  event.preventDefault();
  document.querySelectorAll('.ui-lane.is-over').forEach((other) => other.classList.toggle('is-over', other === lane));
  lane.classList.add('is-over');
});
document.addEventListener('drop', (event) => {
  const lane = event.target.closest?.('[data-ui-drop]');
  if (!lane || !dragged) return;
  event.preventDefault();
  if (!lane.contains(dragged)) {
    const board = lane.closest('[data-ui-board]');
    window.htmx.ajax('POST', dragged.dataset.uiDrag, {
      values: { status: lane.dataset.uiDrop, back: board.dataset.uiBoard },
      target: board.dataset.uiError,
      swap: 'innerHTML',
    });
  }
  endDrag();
});

// Every write carries the CSRF token of the cookie; forms need no hidden field.
document.addEventListener('htmx:configRequest', (event) => {
  if (event.detail.verb === 'get') return;
  const cookie = document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='));
  if (cookie) event.detail.headers['X-XSRF-TOKEN'] = decodeURIComponent(cookie.slice('XSRF-TOKEN='.length));
});

document.addEventListener('htmx:afterSettle', (event) => {
  if (event.detail.target?.id === 'sh-outlet') liftTrail();
  document.querySelectorAll('dialog[data-ui-autoopen]:not([open])').forEach((dialog) => dialog.showModal());
  refine();
  markActive();
});
document.addEventListener('htmx:pushedIntoHistory', markActive);
document.addEventListener('htmx:sendError', () => { document.getElementById('sh-offline').hidden = false; });
document.addEventListener('htmx:beforeRequest', () => { document.getElementById('sh-offline').hidden = true; });

applyTheme(stored('app.theme', 'dark'));
applyRail(stored('app.rail', 'expanded'));
markActive();
liftTrail();
refine();
