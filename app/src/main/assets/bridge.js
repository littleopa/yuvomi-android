// Injected at document start (server origin only).
// Android WebView has no Notification / PushManager API. This shim maps the
// standard Web Push API onto UnifiedPush, so the unchanged Yuvomi web app can
// subscribe: the server keeps sending plain RFC 8030/8291 Web Push to the
// UnifiedPush endpoint; the app decrypts and shows the notification natively.
(function () {
  'use strict';
  if (window.__yuvomiShim || !window.YuvomiNative) return;
  window.__yuvomiShim = true;
  var N = window.YuvomiNative;

  function toB64u(input) {
    var u8 = input instanceof ArrayBuffer ? new Uint8Array(input)
      : new Uint8Array(input.buffer, input.byteOffset, input.byteLength);
    var s = '';
    for (var i = 0; i < u8.length; i++) s += String.fromCharCode(u8[i]);
    return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }
  function fromB64u(s) {
    s = s.replace(/-/g, '+').replace(/_/g, '/');
    while (s.length % 4) s += '=';
    var bin = atob(s), u8 = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) u8[i] = bin.charCodeAt(i);
    return u8;
  }

  var pending = {}, seq = 0;
  window.__yuvomiResolve = function (id, ok, value) {
    var p = pending[id];
    if (!p) return;
    delete pending[id];
    if (ok) p.resolve(value);
    else p.reject(new DOMException(value || 'Push registration failed', 'NotAllowedError'));
  };
  function call(method) {
    var args = Array.prototype.slice.call(arguments, 1);
    return new Promise(function (resolve, reject) {
      var id = ++seq;
      pending[id] = { resolve: resolve, reject: reject };
      N[method].apply(N, [id].concat(args));
    });
  }

  // --- Notification ---------------------------------------------------------
  function show(title, opts) {
    opts = opts || {};
    var url = (opts.data && opts.data.url) || location.pathname + location.search;
    N.notify(String(title || ''), String(opts.body || ''), String(opts.tag || ''), String(url));
  }
  function YNotification(title, opts) {
    show(title, opts);
    this.title = title;
    this.body = (opts && opts.body) || '';
    this.tag = (opts && opts.tag) || '';
    this.onclick = null; this.onclose = null; this.onerror = null; this.onshow = null;
  }
  YNotification.prototype.close = function () {};
  YNotification.prototype.addEventListener = function () {};
  YNotification.prototype.removeEventListener = function () {};
  Object.defineProperty(YNotification, 'permission', { get: function () { return N.permission(); } });
  YNotification.maxActions = 0;
  YNotification.requestPermission = function (cb) {
    return call('requestPermission').then(function (r) { if (typeof cb === 'function') cb(r); return r; });
  };
  window.Notification = YNotification;

  // --- PushManager ----------------------------------------------------------
  function makeSub(json) {
    if (!json) return null;
    var d = JSON.parse(json);
    return {
      endpoint: d.endpoint,
      expirationTime: null,
      options: {
        userVisibleOnly: true,
        applicationServerKey: d.vapid ? fromB64u(d.vapid).buffer : null,
      },
      getKey: function (name) { return d.keys[name] ? fromB64u(d.keys[name]).buffer : null; },
      toJSON: function () {
        return { endpoint: d.endpoint, expirationTime: null, keys: { p256dh: d.keys.p256dh, auth: d.keys.auth } };
      },
      unsubscribe: function () { return call('unsubscribe').then(function () { return true; }); },
    };
  }
  var pushManager = {
    getSubscription: function () { return Promise.resolve(makeSub(N.getSubscription())); },
    subscribe: function (options) {
      var key = options && options.applicationServerKey;
      if (key && typeof key !== 'string') key = toB64u(key);
      return call('subscribe', key || '').then(makeSub);
    },
    permissionState: function () {
      var p = N.permission();
      return Promise.resolve(p === 'default' ? 'prompt' : p);
    },
  };
  function PushManager() { throw new TypeError('Illegal constructor'); }
  PushManager.supportedContentEncodings = ['aes128gcm'];
  window.PushManager = PushManager;

  if (window.ServiceWorkerRegistration) {
    var proto = ServiceWorkerRegistration.prototype;
    Object.defineProperty(proto, 'pushManager', { get: function () { return pushManager; }, configurable: true });
    proto.showNotification = function (title, opts) { show(title, opts); return Promise.resolve(); };
    proto.getNotifications = function () { return Promise.resolve([]); };
  }
})();
