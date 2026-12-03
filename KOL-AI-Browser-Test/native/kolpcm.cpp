#include <jni.h>
#include <array>
#include <cmath>
#include <algorithm>
#include <cstdint>
struct Ring{std::array<int16_t,480*64> a{};size_t r=0,n=0;double phase=0,ratio=1,occupancy=0;bool started=false;uint64_t silentTrim=0;};
static Ring* R(jlong h){return reinterpret_cast<Ring*>(h);}
#define F(n) Java_io_github_sparkcyf_voicesipagent_app_KolNativeAudio_##n
extern "C" JNIEXPORT jlong JNICALL F(create)(JNIEnv*,jobject){return reinterpret_cast<jlong>(new Ring());}
extern "C" JNIEXPORT void JNICALL F(destroy)(JNIEnv*,jobject,jlong h){delete R(h);}
extern "C" JNIEXPORT void JNICALL F(clear)(JNIEnv*,jobject,jlong h){auto*p=R(h);p->r=p->n=0;p->phase=0;p->ratio=1;p->occupancy=0;p->started=false;p->silentTrim=0;}
extern "C" JNIEXPORT jint JNICALL F(size)(JNIEnv*,jobject,jlong h){return R(h)->n/480;}
extern "C" JNIEXPORT jboolean JNICALL F(offer)(JNIEnv*e,jobject,jlong h,jbyteArray data){auto*p=R(h);if(e->GetArrayLength(data)!=960||p->n+480>p->a.size())return false;jbyte b[960];e->GetByteArrayRegion(data,0,960,b);for(int i=0;i<480;i++){p->a[(p->r+p->n)%p->a.size()]=static_cast<int16_t>(static_cast<uint8_t>(b[2*i])|(static_cast<uint16_t>(static_cast<uint8_t>(b[2*i+1]))<<8));p->n++;}return true;}
extern "C" JNIEXPORT jshortArray JNICALL F(read)(JNIEnv*e,jobject,jlong h,jint target){auto*p=R(h);if(!p->started){p->occupancy=target;p->started=true;}
// Only trim the oldest complete quiet frame; keep voiced PCM in original order.
if(p->n>static_cast<size_t>(target+6)*480){int peak=0;for(size_t i=0;i<480;i++)peak=std::max(peak,std::abs(static_cast<int>(p->a[(p->r+i)%p->a.size()])));if(peak<96){p->r=(p->r+480)%p->a.size();p->n-=480;p->silentTrim++;}}
p->occupancy+=(p->n/480.0-p->occupancy)*0.006;double err=p->occupancy-target;double want=std::clamp(1.0+(std::abs(err)>1.0?err-std::copysign(1.0,err):0.0)*0.0008,0.997,1.003);p->ratio+=(want-p->ratio)*0.025;size_t need=static_cast<size_t>(p->phase+479*p->ratio)+2;if(p->n<need)return nullptr;jshort o[480];for(int i=0;i<480;i++){double x=p->phase+i*p->ratio;size_t j=static_cast<size_t>(x);double a=p->a[(p->r+j)%p->a.size()],b=p->a[(p->r+j+1)%p->a.size()];o[i]=static_cast<jshort>(std::lround(a+(b-a)*(x-j)));}double next=p->phase+480*p->ratio;size_t used=std::min(p->n,static_cast<size_t>(next));p->r=(p->r+used)%p->a.size();p->n-=used;p->phase=next-used;auto out=e->NewShortArray(480);if(out)e->SetShortArrayRegion(out,0,480,o);return out;}
