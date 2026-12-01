// Experimental compatibility adapter. No provider-specific event names reach the phone.
// Live has no output-audio-done or complete transcript events: boundaries below are estimates.
import {randomUUID} from 'node:crypto';
export function liveAdapter({profile,toPhone,toProvider,fail,clock=globalThis}) {
  let started=false, configured=false, firstGreeting=true, waitingTools=false, finished=false;
  let audioTimer=null, userTimer=null, audioId=null, inputId=null, speaking=false, assistantText='', userText='', pendingEnd=false;
  const seen=new Set(), pendingCalls=new Set();
  const send=(type,fields={})=>toPhone({type,...fields});
  const clear=(t)=>{if(t!==null)clock.clearTimeout(t)};
  function flushUser(){
    clear(userTimer);userTimer=null;
    if(inputId&&userText)send('conversation.item.input_audio_transcription.completed',{item_id:inputId,transcript:userText});
    inputId=null;userText='';
    if(speaking){speaking=false;send('input_audio_buffer.speech_stopped');}
  }
  function finishAudio(){
    clear(audioTimer);audioTimer=null;
    if(!audioId)return;
    if(assistantText)send('response.output_audio_transcript.done',{item_id:audioId,transcript:assistantText});
    if(pendingEnd){send('response.function_call_arguments.done',{name:'end_call'});pendingEnd=false;}
    send('response.done',{response:{id:audioId,status:'completed',output:[]}});
    audioId=null;assistantText='';
  }
  function armAudio(){clear(audioTimer);audioTimer=clock.setTimeout(finishAudio,1200);}
  function beginAudio(){
    if(!audioId){audioId='live-'+randomUUID();send('response.created',{response:{id:audioId}});}
    armAudio();
  }
  function say(instructions){
    toProvider({type:'session.commentary.append',delegation_id:null,content:String(instructions).slice(0,1000)});
  }
  return {
    fromPhone(e){
      if(finished)return;
      if(e.type==='session.update'&&!configured){
        configured=true;
        const s=e.session||{}, audio=s.audio||{}, tools=(s.tools||[]).filter(t=>t.type==='function'&&['save_test_order','end_call'].includes(t.name));
        const rules=String(s.instructions||'');
        const greeting='Start med: Hei, KØL Grill & Pizza. Jeg er KI-assistent, og samtalen skrives ned. Hva ønsker du å bestille? Vent deretter.';
        const closed=tools.length===0;
        toProvider({type:'session.start',session:{
          model:profile.model,
          instructions:closed?'Du er en norsk KI-telefonassistent. Følg kun beskjed om stengt restaurant og ikke ta imot bestillinger.':
            'Snakk kort, naturlig norsk bokmål. Lytt uten å avbryte. Deleger meny, priser, allergener og bestillingslagring til backend. Aldri gjett. Oppsummer ordren og vent på tydelig ja før lagring. Følg backendens bekreftede resultat.',
          input:[{type:'message',role:'developer',content:[{type:'input_text',text:closed?rules:greeting}]}],
          audio:{format:{type:'audio/pcm',rate:24000},output:{voice:audio.output?.voice||'marin'}},
          delegation:{type:'responses',responses:{model:profile.backend,
            instructions:rules+'\nBruk bare faktiske menyvalg. Kall save_test_order kun etter at kunden tydelig bekreftet hele ordren. Ikke lov SMS eller hentetid. Kall end_call kun etter avskjed. Ikke kall begge verktøy i samme svar.',
            tools:tools.map(t=>({...t,strict:true})),tool_choice:'auto'}}
        }});
        return;
      }
      if(!started)return fail('live_not_ready');
      if(e.type==='input_audio_buffer.append'){
        const pcm=Buffer.from(String(e.audio||''),'base64');let energy=0;
        for(let i=0;i+1<pcm.length;i+=2)energy+=Math.abs(pcm.readInt16LE(i));
        if(pcm.length>0&&energy/(pcm.length/2)>300){
          if(!speaking){speaking=true;inputId='live-user-'+randomUUID();send('input_audio_buffer.speech_started');send('input_audio_buffer.committed',{item_id:inputId});}
          clear(userTimer);userTimer=clock.setTimeout(flushUser,700);
        }
        toProvider({type:'session.input_audio.append',audio:e.audio});return;
      }
      if(e.type==='response.create'){
        if(firstGreeting){firstGreeting=false;return;}
        if(waitingTools){waitingTools=false;toProvider({type:'response.create'});return;}
        if(e.response?.instructions){
          toProvider({type:'session.input_audio.mute'});
          say(e.response.instructions);return;
        }
        toProvider({type:'response.create'});return;
      }
      if(e.type==='conversation.item.create'&&e.item?.type==='function_call_output'){
        if(!pendingCalls.delete(e.item.call_id))return fail('unknown_tool_result');
        toProvider({type:'response.item.create',item:e.item});waitingTools=true;return;
      }
      fail('unsupported_phone_event');
    },
    fromProvider(e){
      if(finished)return;
      switch(e.type){
        case 'session.started':started=true;send('session.updated');break;
        case 'session.output_audio.delta':beginAudio();send('response.output_audio.delta',{delta:e.delta});break;
        case 'session.output_transcript.delta':beginAudio();assistantText+=String(e.delta||'');send('response.output_audio_transcript.delta',{item_id:audioId});break;
        case 'session.input_transcript.delta':
          if(!inputId){inputId='live-user-'+randomUUID();send('input_audio_buffer.committed',{item_id:inputId});}
          userText+=String(e.delta||'');clear(userTimer);userTimer=clock.setTimeout(flushUser,700);break;
        case 'response.event':{
          const inner=e.event||{};
          if(inner.type==='response.completed'){
            const calls=(inner.response?.output||[]).filter(t=>t.type==='function_call'&&['save_test_order','end_call'].includes(t.name)&&typeof t.call_id==='string'&&!seen.has(t.call_id));
            for(const t of calls){seen.add(t.call_id);if(t.name==='save_test_order')pendingCalls.add(t.call_id);}
            const save=calls.filter(t=>t.name==='save_test_order');
            if(save.length)send('response.done',{response:{id:'live-tool-'+randomUUID(),status:'completed',output:save}});
            if(calls.some(t=>t.name==='end_call')&&!save.length){pendingEnd=true;if(audioId)armAudio();}
          } else if(['response.failed','response.incomplete'].includes(inner.type))fail('live_backend_failed');
          break;
        }
        case 'error':fail(e.error?.code||'live_error');break;
        case 'session.closed':finishAudio();flushUser();finished=true;break;
        default:break;
      }
    },
    close(){clear(audioTimer);clear(userTimer);finished=true;}
  };
}
