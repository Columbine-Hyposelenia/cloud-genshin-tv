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
  const probe = {
    counts: {},
    events: [],
    lock: 0,
    active: "",
    focus: "",
    visibility: "",
    url: location.href,
    installedAt: Date.now(),
    lastEventAt: 0,
    motion: { n: 0, mx: 0, my: 0, nmx: 0, nmy: 0, lastMx: 0, lastMy: 0 },
    media: []
  };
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

  function baseRecord(ev, isMove) {
    if (!ev || !ev.isTrusted) {
      return null;
    }
    const sample = {
      type: ev.type,
      trusted: !!ev.isTrusted,
      target: targetLabel(ev.target)
    };
    if ("pointerType" in ev) {
      sample.pt = ev.pointerType || "";
    }
    if ("button" in ev) {
      sample.button = ev.button;
    }
    if ("buttons" in ev) {
      sample.buttons = ev.buttons;
    }
    if ("clientX" in ev) {
      sample.x = Math.round(ev.clientX || 0);
      sample.y = Math.round(ev.clientY || 0);
    }
    if ("movementX" in ev) {
      sample.mx = Math.round((ev.movementX || 0) * 10) / 10;
      sample.my = Math.round((ev.movementY || 0) * 10) / 10;
    }
    return sample;
  }

  function record(ev, isMove) {
    if (!ev || !ev.isTrusted) {
      return;
    }
    probe.counts[ev.type] = (probe.counts[ev.type] || 0) + 1;
    probe.lastEventAt = Date.now();
    if (isMove && "movementX" in ev) {
      const mx = Math.round((ev.movementX || 0) * 10) / 10;
      const my = Math.round((ev.movementY || 0) * 10) / 10;
      probe.motion.n += 1;
      probe.motion.mx = Math.round((probe.motion.mx + mx) * 10) / 10;
      probe.motion.my = Math.round((probe.motion.my + my) * 10) / 10;
      probe.motion.lastMx = mx;
      probe.motion.lastMy = my;
      if (mx !== 0) {
        probe.motion.nmx += 1;
      }
      if (my !== 0) {
        probe.motion.nmy += 1;
      }
    }
    const limit = isMove ? 8 : 30;
    const sample = baseRecord(ev, isMove);
    if (sample && probe.events.length < limit) {
      probe.events.push(sample);
    }
  }

  function recordKey(ev) {
    if (!ev || !ev.isTrusted) {
      return;
    }
    probe.counts[ev.type] = (probe.counts[ev.type] || 0) + 1;
    probe.lastEventAt = Date.now();
    if (probe.events.length < 30) {
      const sample = baseRecord(ev, false);
      sample.key = ev.key || "";
      sample.code = ev.code || "";
      sample.repeat = ev.repeat ? 1 : 0;
      sample.location = ev.location;
      sample.mod = (ev.ctrlKey ? "C" : "") + (ev.altKey ? "A" : "")
        + (ev.shiftKey ? "S" : "") + (ev.metaKey ? "M" : "");
      probe.events.push(sample);
    }
  }

  function recordWheel(ev) {
    if (!ev || !ev.isTrusted) {
      return;
    }
    probe.counts[ev.type] = (probe.counts[ev.type] || 0) + 1;
    probe.lastEventAt = Date.now();
    if (probe.events.length < 30) {
      const sample = baseRecord(ev, true);
      sample.deltaX = Math.round(ev.deltaX * 10) / 10;
      sample.deltaY = Math.round(ev.deltaY * 10) / 10;
      sample.deltaZ = Math.round(ev.deltaZ * 10) / 10;
      sample.deltaMode = ev.deltaMode;
      probe.events.push(sample);
    }
  }

  const downUp = ["pointerdown", "pointerup", "mousedown", "mouseup",
    "touchstart", "touchend", "contextmenu"];
  const moves = ["pointermove", "mousemove", "touchmove"];
  const keyboard = ["keydown", "keyup"];
  const wheels = ["wheel"];
  downUp.forEach((name) => document.addEventListener(name, (ev) => record(ev, false),
    { capture: true, passive: true }));
  moves.forEach((name) => document.addEventListener(name, (ev) => record(ev, true),
    { capture: true, passive: true }));
  keyboard.forEach((name) => document.addEventListener(name, recordKey,
    { capture: true, passive: true }));
  wheels.forEach((name) => document.addEventListener(name, recordWheel,
    { capture: true, passive: true }));

  function recordLock(ev) {
    if (!ev) {
      return;
    }
    probe.counts[ev.type] = (probe.counts[ev.type] || 0) + 1;
    probe.lastEventAt = Date.now();
    if (probe.events.length < 30) {
      const locked = document.pointerLockElement;
      probe.events.push({
        type: ev.type,
        trusted: !!ev.isTrusted,
        target: targetLabel(ev.target),
        locked: locked ? targetLabel(locked) : ""
      });
    }
  }

  function mediaSnapshot() {
    const out = [];
    try {
      const nodes = document.querySelectorAll("video,canvas");
      for (let i = 0; i < nodes.length && out.length < 6; i += 1) {
        const node = nodes[i];
        if (node.tagName === "VIDEO") {
          out.push({
            tag: "VIDEO",
            readyState: node.readyState,
            paused: node.paused ? 1 : 0,
            currentTime: Math.round(node.currentTime * 1000) / 1000,
            duration: isFinite(node.duration) ? Math.round(node.duration * 1000) / 1000 : -1,
            width: node.videoWidth,
            height: node.videoHeight,
            error: node.error ? node.error.code : 0
          });
        } else {
          out.push({
            tag: "CANVAS",
            width: node.width,
            height: node.height
          });
        }
      }
    } catch (e) {
    }
    return out;
  }

  function refreshLock() {
    probe.lock = document.pointerLockElement ? 1 : 0;
    probe.active = (document.activeElement && document.activeElement.tagName) || "";
    probe.focus = document.hasFocus ? (document.hasFocus() ? 1 : 0) : -1;
    probe.visibility = document.visibilityState || "";
    probe.url = location.href;
    probe.media = mediaSnapshot();
  }
  document.addEventListener("pointerlockchange", (ev) => {
    refreshLock();
    recordLock(ev);
  }, true);
  document.addEventListener("pointerlockerror", recordLock, true);
  window.addEventListener("focus", refreshLock, true);
  window.addEventListener("blur", refreshLock, true);
  document.addEventListener("visibilitychange", refreshLock, true);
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
  const code = "(function(){"
    + "var p=window.__cgInputProbe;"
    + "if(!p){return JSON.stringify({present:0,url:location.href});}"
    + "p.active=(document.activeElement&&document.activeElement.tagName)||'';"
    + "p.focus=document.hasFocus?(document.hasFocus()?1:0):-1;"
    + "p.visibility=document.visibilityState||'';"
    + "p.url=location.href;"
    + "p.media=p.media||[];"
    + "var out={present:1,installedAt:p.installedAt,lastEventAt:p.lastEventAt,"
    + "counts:p.counts,events:p.events,lock:p.lock,active:p.active,focus:p.focus,"
    + "visibility:p.visibility,url:p.url,motion:p.motion,media:p.media};"
    + "p.events=[];return JSON.stringify(out);})()";
  try {
    const result = await browser.tabs.executeScript(tabId, {
      code: code,
      allFrames: true,
      matchAboutBlank: true
    });
    if (!result) {
      return;
    }
    const frames = [];
    let present = 0;
    let active = "";
    let focus = -1;
    let visibility = "";
    let url = "";
    let lock = 0;
    let lastEventAt = 0;
    let media = [];
    const motion = { n: 0, mx: 0, my: 0, nmx: 0, nmy: 0, lastMx: 0, lastMy: 0 };
    const counts = {};
    let hasEvents = false;
    for (const value of result) {
      if (!value) {
        continue;
      }
      let probe;
      try {
        probe = typeof value === "string" ? JSON.parse(value) : value;
      } catch (e) {
        continue;
      }
      frames.push(probe);
      if (probe.present === 1) {
        present = 1;
        active = probe.active || active;
        focus = probe.focus != null ? probe.focus : focus;
        visibility = probe.visibility || visibility;
        url = probe.url || url;
        lock = probe.lock ? 1 : lock;
        lastEventAt = Math.max(lastEventAt, probe.lastEventAt || 0);
        if (probe.media && probe.media.length > 0) {
          media = probe.media;
        }
        if (probe.motion) {
          motion.n += probe.motion.n || 0;
          motion.mx = Math.round((motion.mx + (probe.motion.mx || 0)) * 10) / 10;
          motion.my = Math.round((motion.my + (probe.motion.my || 0)) * 10) / 10;
          motion.nmx += probe.motion.nmx || 0;
          motion.nmy += probe.motion.nmy || 0;
          motion.lastMx = probe.motion.lastMx || 0;
          motion.lastMy = probe.motion.lastMy || 0;
        }
        if (probe.counts) {
          for (const name in probe.counts) {
            counts[name] = (counts[name] || 0) + probe.counts[name];
          }
        }
        if (probe.events && probe.events.length > 0) {
          hasEvents = true;
        }
      }
    }
    const summary = JSON.stringify({
      frames: frames.length,
      present: present,
      counts: counts,
      lock: lock,
      active: active,
      focus: focus,
      visibility: visibility,
      url: url,
      lastEventAt: lastEventAt,
      motion: motion,
      media: media
    });
    if (hasEvents || summary !== lastProbeSummary) {
      lastProbeSummary = summary;
      postNative({
        type: "inputProbe",
        payload: JSON.stringify({ summary: summary, frames: frames })
      });
    }
  } catch (e) {
  }
}

try {
  browser.tabs.onUpdated.addListener((tabId, info) => {
    if (info.status === "complete") {
      applyFilter();
      installProbe();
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
