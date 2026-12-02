// KØL extension API v1: pure isolated metadata processing.
// No access to caller PCM, ChatGPT, device permissions, cookies or printer.
Object.freeze(window.KolExtension = {
  apiVersion: 1,
  onEvent(event) {
    if (event.type === "selfTest") return {ok:true, apiVersion:1, message:"KOL extension runtime ready"};
    return {ok:false};
  }
});
