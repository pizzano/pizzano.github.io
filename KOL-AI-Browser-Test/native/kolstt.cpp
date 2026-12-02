#include <jni.h>
#include <whisper.h>
#include <string>
#include <vector>
#include <algorithm>
extern "C" JNIEXPORT jlong JNICALL Java_io_github_sparkcyf_voicesipagent_app_KolWhisper_open(JNIEnv* e,jobject,jstring path){
 const char* p=e->GetStringUTFChars(path,nullptr);
 auto params=whisper_context_default_params();params.use_gpu=false;
 auto* c=whisper_init_from_file_with_params(p,params);e->ReleaseStringUTFChars(path,p);
 if(c&&!whisper_is_multilingual(c)){whisper_free(c);return 0;}
 return reinterpret_cast<jlong>(c);
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_io_github_sparkcyf_voicesipagent_app_KolWhisper_decode(JNIEnv* e,jobject,jlong handle,jshortArray audio){
 auto* c=reinterpret_cast<whisper_context*>(handle);
 if(!c||!audio)return nullptr;
 int n=e->GetArrayLength(audio);if(n<3200||n>192000)return nullptr;
 std::vector<jshort> pcm(n);e->GetShortArrayRegion(audio,0,n,pcm.data());
 std::vector<float> f(n);for(int i=0;i<n;i++)f[i]=pcm[i]/32768.0f;
 auto p=whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
 p.language="no";p.n_threads=2;p.translate=false;p.no_context=true;p.no_timestamps=true;
 p.print_progress=false;p.print_realtime=false;p.print_timestamps=false;p.print_special=false;
 if(whisper_full(c,p,f.data(),n)!=0)return nullptr;
 std::string t;double total=0;int count=0;
 for(int i=0;i<whisper_full_n_segments(c);i++){t+=whisper_full_get_segment_text(c,i);
 for(int j=0;j<whisper_full_n_tokens(c,i);j++){if(whisper_full_get_token_id(c,i,j)>=whisper_token_eot(c))continue;total+=whisper_full_get_token_p(c,i,j);count++;}}
 std::string out=std::to_string(count?total/count:0)+"\n"+t;
 auto bytes=e->NewByteArray(out.size());e->SetByteArrayRegion(bytes,0,out.size(),reinterpret_cast<const jbyte*>(out.data()));return bytes;
}
extern "C" JNIEXPORT void JNICALL Java_io_github_sparkcyf_voicesipagent_app_KolWhisper_release(JNIEnv*,jobject,jlong h){if(h)whisper_free(reinterpret_cast<whisper_context*>(h));}
