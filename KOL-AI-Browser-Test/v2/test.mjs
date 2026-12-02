import assert from "node:assert/strict";import {readFileSync} from "node:fs";import vm from "node:vm";
const read=n=>readFileSync(new URL(n,import.meta.url),"utf8");
const cfg=JSON.parse(read("settings-v7.js").trim().replace(/^window.KolSettings = /,"").replace(/;$/,""));
assert.equal(cfg.apiVersion,7);assert.equal(cfg.assistantSelector,"");assert.ok(cfg.readerSelectors.length>0);
const atom=/^(?:div|p|span|section|article|main|\.[A-Za-z0-9_-]+|\[data-testid="[A-Za-z0-9_-]+"\]|\[data-message-author-role="(?:assistant|user)"\]|\[data-message-role="(?:assistant|user)"\]|[ >])+$/;
for(const s of [...cfg.readerSelectors,cfg.transcriptWrapper])assert.ok(atom.test(s));assert.ok(!atom.test("input[type=password]"));assert.ok(!atom.test("fetch('x')"));
const j=read("../overlay/digital-mic.js");new vm.Script(j);new vm.Script(read("web-inspector.js"));
assert.ok(j.includes("!['Onaylı seçici','Voice transcript'].includes(event.source)"));assert.ok(j.includes("nodes.length===1"));
console.log("Default rules, selector syntax, code syntax and closing guard presence: PASS");
