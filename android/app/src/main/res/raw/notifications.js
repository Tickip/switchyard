// Gives a page the website notifications that Android's web view lacks. Runs before the page's own
// scripts, in the site's own pages only. NoteRules.kt has the app's side: everything sent from here is
// checked there, so nothing in this file is a safeguard.
(function (permission) {
  'use strict';
  const app = window.switchyardNotifications;
  if (!app || window !== window.top) return;

  const live = new Map(); // The ones showing, by the number they have in this page.
  const numbers = new WeakMap();
  const registrations = new WeakMap(); // Those made with showNotification.
  let last = 0;
  let waiting = [];
  let away = false;

  const send = (message) => app.postMessage(JSON.stringify(message));

  /** onclick and the like, in the order in which they were set among the other listeners. */
  function handlers(type, names) {
    for (const name of names) {
      const set = new WeakMap();
      Object.defineProperty(type.prototype, 'on' + name, {
        configurable: true,
        enumerable: true,
        get() { return set.get(this) || null; },
        set(handler) {
          if (!set.has(this)) {
            this.addEventListener(name, (event) => {
              const now = set.get(this);
              if (now) now.call(this, event);
            });
          }
          set.set(this, typeof handler === 'function' ? handler : null);
        },
      });
    }
  }

  function gone(number) {
    const note = live.get(number);
    if (!note) return;
    live.delete(number);
    note.dispatchEvent(new Event('close'));
  }

  // ── Notification ───────────────────────────────────────────────

  class Notification extends EventTarget {
    constructor(title, options) {
      if (arguments.length === 0) {
        throw new TypeError("Failed to construct 'Notification': 1 argument required, but only 0 present.");
      }
      super();
      const o = options || {};
      const text = (name, otherwise = '') => (o[name] === undefined ? otherwise : String(o[name]));
      const fields = {
        title: String(title),
        body: text('body'),
        tag: text('tag'),
        dir: text('dir', 'auto'),
        lang: text('lang'),
        // Known to the page, but never loaded.
        icon: text('icon'),
        badge: text('badge'),
        image: text('image'),
        data: o.data === undefined ? null : structuredClone(o.data),
        silent: o.silent === undefined || o.silent === null ? null : Boolean(o.silent),
        renotify: Boolean(o.renotify),
        requireInteraction: Boolean(o.requireInteraction),
        timestamp: o.timestamp === undefined ? Date.now() : Number(o.timestamp),
        vibrate: Object.freeze([].concat(o.vibrate === undefined ? [] : o.vibrate)),
        actions: Object.freeze([]),
      };
      if (fields.renotify && !fields.tag) {
        throw new TypeError("Failed to construct 'Notification': Notifications which set the renotify flag must specify a non-empty tag.");
      }
      for (const name in fields) Object.defineProperty(this, name, { value: fields[name], enumerable: true });

      if (permission !== 'granted') {
        setTimeout(() => this.dispatchEvent(new Event('error')));
        return;
      }
      // The new one takes the place of the one with the same tag.
      if (fields.tag) for (const [number, note] of live) if (note.tag === fields.tag) live.delete(number);
      const number = ++last;
      live.set(number, this);
      numbers.set(this, number);
      send({
        do: 'show',
        id: number,
        title: fields.title.slice(0, 200),
        body: fields.body.slice(0, 1000),
        tag: fields.tag.slice(0, 500),
        silent: fields.silent === true,
        renotify: fields.renotify,
      });
    }

    close() {
      const number = numbers.get(this);
      if (!live.delete(number)) return;
      send({ do: 'close', id: number });
      setTimeout(() => this.dispatchEvent(new Event('close')));
    }

    static get permission() { return permission; }
    static get maxActions() { return 0; }

    static requestPermission(callback) {
      const answer = permission !== 'default' ? Promise.resolve(permission) : new Promise((resolve) => {
        if (waiting.push(resolve) === 1) send({ do: 'ask' });
      });
      if (typeof callback === 'function') answer.then(callback);
      return answer;
    }

    get [Symbol.toStringTag]() { return 'Notification'; }
  }
  handlers(Notification, ['click', 'show', 'close', 'error']);
  Object.defineProperty(window, 'Notification', { value: Notification, writable: true, configurable: true });

  // ── from a service worker's registration, when the page itself asks ──

  if (window.ServiceWorkerRegistration) {
    const add = (name, value) =>
      Object.defineProperty(ServiceWorkerRegistration.prototype, name, { value, writable: true, configurable: true, enumerable: true });
    add('showNotification', async function showNotification(title, options) {
      if (arguments.length === 0) {
        throw new TypeError("Failed to execute 'showNotification' on 'ServiceWorkerRegistration': 1 argument required, but only 0 present.");
      }
      if (permission !== 'granted') {
        throw new TypeError("Failed to execute 'showNotification' on 'ServiceWorkerRegistration': No notification permission has been granted for this origin.");
      }
      registrations.set(new Notification(title, options), this);
    });
    add('getNotifications', async function getNotifications(filter) {
      const tag = filter && filter.tag ? String(filter.tag) : '';
      return [...live.values()].filter((note) => registrations.get(note) === this && (!tag || note.tag === tag));
    });
  }

  // ── navigator.permissions ──────────────────────────────────────

  class PermissionStatus extends EventTarget {
    get name() { return 'notifications'; }
    get state() { return permission === 'default' ? 'prompt' : permission; }
    get [Symbol.toStringTag]() { return 'PermissionStatus'; }
  }
  handlers(PermissionStatus, ['change']);
  const status = new PermissionStatus();
  if (window.Permissions) {
    const query = Permissions.prototype.query;
    Permissions.prototype.query = function (what) {
      return what && what.name === 'notifications' ? Promise.resolve(status) : query.apply(this, arguments);
    };
  }

  // ── whether the page is on screen ──────────────────────────────
  // While the app lets a page run out of sight, the web view itself takes it to be visible.
  // Many sites only notify when they are not.

  const visibility = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState').get;
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => (away ? 'hidden' : visibility.call(document)) });
  Object.defineProperty(document, 'hidden', { configurable: true, get: () => document.visibilityState !== 'visible' });

  // ── what the app says ──────────────────────────────────────────

  app.addEventListener('message', (event) => {
    const said = JSON.parse(event.data);
    if (said.permission && said.permission !== permission) {
      permission = said.permission;
      status.dispatchEvent(new Event('change'));
    }
    if (said.answer) {
      const asked = waiting;
      waiting = [];
      asked.forEach((resolve) => resolve(permission));
    }
    if (said.away !== undefined && said.away !== away) {
      const before = document.visibilityState;
      away = said.away;
      if (document.visibilityState !== before) document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
    }
    const note = live.get(said.id);
    if (!note) return;
    if (said.event === 'close') return gone(said.id);
    if (said.event === 'error') live.delete(said.id);
    note.dispatchEvent(new Event(said.event, { cancelable: said.event === 'click' }));
    // A tap also takes it off the phone's screen.
    if (said.event === 'click') gone(said.id);
  });
  send({ do: 'hello' });
})
