// Installed before the Svelte entry point, only in the Android build.
(() => {
  const events = new Set();
  const calls = new Map();
  const queue = [];
  let port;
  let serial = 0;
  if (!localStorage.getItem("flecten.locale") && navigator.language.split("-")[0] === "ru")
    localStorage.setItem("flecten.locale", "ru");
  function send(packet) {
    const data = JSON.stringify(packet);
    if (new TextEncoder().encode(data).length > 4194304) return false;
    if (port) port.postMessage(data);
    else queue.push(data);
    return true;
  }
  function call(method, value = null) {
    return new Promise((resolve, reject) => {
      const id = ++serial;
      calls.set(id, { resolve, reject });
      send({ method, value, id });
    });
  }
  window.addEventListener("message", (event) => {
    if (port || event.source || event.data !== "flecten.android" || event.ports.length !== 1) return;
    port = event.ports[0];
    port.onmessage = ({ data }) => {
      const message = JSON.parse(data);
      if (message.androidReply) {
        const callback = calls.get(message.androidReply);
        calls.delete(message.androidReply);
        if (message.error) callback?.reject(new Error(message.error));
        else callback?.resolve(message.value);
      } else {
        for (const listener of events) listener(message);
      }
    };
    for (const packet of queue.splice(0)) port.postMessage(packet);
  });
  window.desktop = {
    mobile: true,
    control() {},
    agent: {
      send: (value) => send({ method: "agent", value }),
      onEvent(listener) {
        events.add(listener);
        return () => events.delete(listener);
      },
    },
    setLocale: (value) => send({ method: "locale", value }),
    setInterfaceScale: (value) => { document.documentElement.style.zoom = value / 100; },
    chooseProject: () => call("projects"),
    selectProject: (path, sessionId) => call("select", { path, sessionId }),
    removeProject: (path) => call("remove", path),
    pickAttachments: () => call("files"),
    openExternal: (url) => call("external", url),
  };
  window.mobileBack = () => {
    const key = new KeyboardEvent("keydown", { key: "Escape", bubbles: true, cancelable: true });
    const overlay = document.querySelector('[role="dialog"]:not([hidden]), dialog[open], [role="menu"]:not([hidden])');
    if (!(document.activeElement ?? document.body).dispatchEvent(key) || overlay) return true;
    const sidebar = document.querySelector(".tb-btn[aria-expanded=true]");
    if (sidebar) { sidebar.click(); return true; }
    const agent = document.querySelector(".mode-switch.is-ide button");
    if (agent) { agent.click(); return true; }
    return false;
  };
})();
