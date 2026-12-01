// The phone sends a signed model ID, not a provider URL or credential.
export const DEFAULT_MODELS = ['gpt-realtime-2.1','gpt-realtime-2.1-mini','gpt-realtime-2','gpt-realtime-mini'];
export const MODEL_ID = /^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$/;
export function makeRegistry(env=process.env) {
  const allowed=(env.KOL_REALTIME_MODELS || DEFAULT_MODELS.join(',')).split(',').map(x=>x.trim()).filter(Boolean);
  if (!allowed.length || allowed.some(x=>!MODEL_ID.test(x)||x.startsWith('gpt-live'))) throw Error('Invalid Realtime model registry');
  const map=new Map(allowed.map(model=>[model,{model,adapter:'realtime'}]));
  if(env.KOL_ENABLE_EXPERIMENTAL_LIVE==='1') {
    if(!MODEL_ID.test(env.KOL_LIVE_BACKEND_MODEL||'')) throw Error('Live backend model required');
    map.set('gpt-live-1.1',{model:'gpt-live-1.1',adapter:'live',backend:env.KOL_LIVE_BACKEND_MODEL});
  }
  return map;
}
export function providerUrl(profile){
  if(profile.adapter==='live') return 'wss://api.openai.com/v1/live/sessions';
  if(profile.adapter==='realtime') return 'wss://api.openai.com/v1/realtime?model='+encodeURIComponent(profile.model);
  throw Error('Unknown provider adapter');
}
