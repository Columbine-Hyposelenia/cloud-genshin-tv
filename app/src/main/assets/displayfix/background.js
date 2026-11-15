"use strict";

const NATIVE_APP = "displayfix";
let nativePort = null;
let currentRevealMode = 0;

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

connectNative();
