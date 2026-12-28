// Apple's web view tells a page it has passkeys, but refuses every request of an app that isn't a browser
// (NotAllowedError within 15 ms, measured 2026-12-28). Google then asked for a passkey or a security key and there was
// no way on. Without the interface it is a browser that has none, and Google asks for the password, a code or the phone.
(function () {
  try {
    delete window.PublicKeyCredential;
    var c = navigator.credentials;
    if (!c) return;
    ["get", "create"].forEach(function (k) {
      var f = c[k];
      if (typeof f !== "function") return;
      Object.defineProperty(c, k, { configurable: true, value: function (o) {
        return o && o.publicKey ? Promise.reject(new DOMException("Not supported", "NotSupportedError")) : f.apply(c, arguments);
      } });
    });
  } catch (e) {}
})();
