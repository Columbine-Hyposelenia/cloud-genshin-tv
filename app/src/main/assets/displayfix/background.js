"use strict";

const NATIVE_APP = "displayfix";
let nativePort = null;
let currentRevealMode = 0;
let lastProbeSummary = "";

function connectNative() {
  try {
    nativePort = browser.runtime.connectNative(NATIVE_APP);
    nativePort.onMessage.addListener((msg) => {
      if (!msg) {
        return;
      }
      if (typeof msg.revealMode === "number") {
        currentRevealMode = msg.revealMode;
        applyFilter();
      }
    });
    nativePort.onDisconnect.addListener(() => {
      nativePort = null;
      setTimeout(connectNative, 5000);
    });
  } catch (e) {
    nativePort = null;
    setTimeout(connectNative, 5000);
  }
}

async function activeTabId() {
  try {
    const tabs = await browser.tabs.query({});
    if (tabs && tabs.length) {
      return tabs[tabs.length - 1].id;
    }
  } catch (e) {
  }
  return null;
}

function postNative(message) {
  try {
    if (nativePort) {
      nativePort.postMessage(message);
    }
  } catch (e) {
  }
}

function installInputProbe() {
  if (window.__cgInputProbe) {
    return;
  }
  const probe = { counts: {}, events: [], lock: 0, active: "", url: location.href };
  window.__cgInputProbe = probe;

  function targetLabel(target) {
    if (!target || !target.tagName) {
      return target && target.nodeName ? String(target.nodeName) : "?";
    }
    const cls = target.className && typeof target.className === "string"
      ? target.className.split(/\s+/)[0] : "";
    return (target.tagName || "?").toLowerCase()
      + (cls ? "." + cls : "")
      + (target.id ? "#" + target.id : "");
  }

  function record(ev, isMove) {
    if (!ev || !ev.isTrusted) {
      return;
    }
    probe.counts[ev.type] = (probe.counts[ev.type] || 0) + 1;
    const limit = isMove ? 8 : 30;
    if (probe.events.length < limit) {
      probe.events.push({
        type: ev.type,
        pt: ev.pointerType || "",
        button: ev.button,
        buttons: ev.buttons,
        trusted: !!ev.isTrusted,
        x: Math.round(ev.clientX || 0),
        y: Math.round(ev.clientY || 0),
        target: targetLabel(ev.target)
      });
    }
  }

  const downUp = ["pointerdown", "pointerup", "mousedown", "mouseup",
    "touchstart", "touchend", "contextmenu"];
  const moves = ["pointermove", "mousemove", "touchmove"];
  downUp.forEach((name) => document.addEventListener(name, (ev) => record(ev, false),
    { capture: true, passive: true }));
  moves.forEach((name) => document.addEventListener(name, (ev) => record(ev, true),
    { capture: true, passive: true }));

  function refreshLock() {
    probe.lock = document.pointerLockElement ? 1 : 0;
    probe.active = (document.activeElement && document.activeElement.tagName) || "";
    probe.url = location.href;
  }
  document.addEventListener("pointerlockchange", refreshLock, true);
  refreshLock();
}

function pageApply(revealMode) {
  const MARK_REVEAL = "__displayFixReveal";
  const REVEAL_STYLE_ID = "__displayFixRevealStyle";

  function collect(root, out) {
    let nodes;
    try {
      nodes = root.querySelectorAll("video,canvas");
    } catch (e) {
      nodes = [];
    }
    for (const node of nodes) {
      out.push(node);
      if (node.shadowRoot) {
        collect(node.shadowRoot, out);
      }
    }
  }

  const media = [];
  collect(document, media);

  let revealStyle = document.getElementById(REVEAL_STYLE_ID);
  const mainVideo = media.length ? media[0] : document.querySelector("video");
  if (revealMode > 0) {
    if (mainVideo) {
      mainVideo[MARK_REVEAL] = true;
      mainVideo.style.opacity = "0";
    }
    if (!revealStyle) {
      revealStyle = document.createElement("style");
      revealStyle.id = REVEAL_STYLE_ID;
      (document.head || document.documentElement).appendChild(revealStyle);
    }
    revealStyle.textContent = "html,body,body *{background:transparent !important;}";
  } else {
    if (revealStyle) {
      revealStyle.textContent = "";
    }
    for (const el of media) {
      if (el[MARK_REVEAL]) {
        el.style.opacity = "";
        el[MARK_REVEAL] = false;
      }
    }
  }
}

async function runInPage(fn) {
  const tabId = await activeTabId();
  if (tabId == null) {
    return;
  }
  const code = "(" + fn.toString() + ")(" + JSON.stringify(currentRevealMode) + ")";
  try {
    await browser.tabs.executeScript(tabId, {
      code: code,
      allFrames: true,
      matchAboutBlank: true
    });
  } catch (e) {
  }
}

async function applyFilter() {
  await runInPage(pageApply);
}

async function installProbe() {
  const tabId = await activeTabId();
  if (tabId == null) {
    return;
  }
  const code = "(" + installInputProbe.toString() + ")()";
  try {
    await browser.tabs.executeScript(tabId, {
      code: code,
      allFrames: true,
      matchAboutBlank: true
    });
  } catch (e) {
  }
}

async function pollInputProbe() {
  const tabId = await activeTabId();
  if (tabId == null) {
    return;
  }
  const code = "(function(){var p=window.__cgInputProbe;if(!p){return null;}"
    + "p.active=(document.activeElement&&document.activeElement.tagName)||'';"
    + "p.url=location.href;var out={counts:p.counts,events:p.events,lock:p.lock,active:p.active,url:p.url};"
    + "p.events=[];return JSON.stringify(out);})()";
  try {
    const result = await browser.tabs.executeScript(tabId, {
      code: code,
      allFrames: true,
      matchAboutBlank: true
    });
    if (result) {
      for (const value of result) {
        if (!value) {
          continue;
        }
        let probe;
        try {
          probe = JSON.parse(value);
        } catch (e) {
          continue;
        }
        const summary = JSON.stringify({
          counts: probe.counts,
          lock: probe.lock,
          active: probe.active,
          url: probe.url
        });
        const hasEvents = probe.events && probe.events.length > 0;
        if (hasEvents || summary !== lastProbeSummary) {
          lastProbeSummary = summary;
          postNative({ type: "inputProbe", payload: value });
        }
        break;
      }
    }
  } catch (e) {
  }
}

try {
  browser.tabs.onUpdated.addListener((tabId, info) => {
    if (info.status === "complete") {
      applyFilter();
    }
  });
} catch (e) {
}

setInterval(applyFilter, 1500);
setTimeout(applyFilter, 800);
setInterval(installProbe, 3000);
setTimeout(installProbe, 1200);
setInterval(pollInputProbe, 2000);

connectNative();
