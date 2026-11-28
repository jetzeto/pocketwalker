// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>
#include <sys/resource.h>
#include <android/log.h>
#include <array>
#include <atomic>
#include <fstream>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>
#include "core/pokewalker/pocketwalker.h"
#include "SaveFile.h"
#include "TcpClient.h"
#include "BuzzerAudio.h"

namespace {
std::string String(JNIEnv* env,jstring value) {
    if(!value) throw std::runtime_error("Missing input");
    const char* chars=env->GetStringUTFChars(value,nullptr);
    if(!chars) throw std::runtime_error("Cannot read input");
    std::string text(chars); env->ReleaseStringUTFChars(value,chars); return text;
}
void Error(JNIEnv* env,const std::exception& error) {
    if(!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),error.what());
}
struct Runtime {
    std::unique_ptr<PocketWalker> emu;
    std::string path;
    std::thread worker;
    std::mutex queueMutex;
    std::vector<std::pair<int,bool>> buttons;
    std::string pendingHost,pendingExpected="*";
    int pendingPort=8081;
    bool connectionChanged=false,pendingServer=false;
    bool motionDirty=false,motionEnabled=false;
    float accelerationX=0,accelerationY=0,accelerationZ=9.80665f;
    unsigned motionPulses=0;
    std::atomic<bool> checkpoint{false};
    std::atomic<bool> stop{false};
    TcpClient tcp;
    BuzzerAudio audio;
    Runtime(const std::string& firmware,const std::string& save):path(save) {
        RomBuffer rom{};
        if(std::filesystem::file_size(firmware)!=rom.size()) throw std::runtime_error("Firmware must be exactly 48 KiB");
        std::ifstream file(firmware,std::ios::binary); file.read(reinterpret_cast<char*>(rom.data()),rom.size());
        if(!file) throw std::runtime_error("Cannot read firmware");
        emu=std::make_unique<PocketWalker>(rom);
        if(std::filesystem::exists(path)) WearSave::Load(*emu,path);
        emu->UseSyntheticSteps(false); emu->UseExternalAccelerometer(false);
        emu->UseFastMode(false); emu->SetBypassPowerSave(false);
        emu->OnTransmitIR([this](uint8_t byte){tcp.SendByte(byte);});
        emu->OnSamplePushed([this](BuzzerInformation info){audio.Push(info);});
        emu->SetHostPoll([this] {
            if(stop) { emu->Stop(); return; }
            std::vector<std::pair<int,bool>> commands;
            {
                std::lock_guard lock(queueMutex); commands.swap(buttons);
                if(connectionChanged) { if(pendingServer)tcp.Host(pendingPort,pendingExpected);else tcp.Configure(pendingHost,pendingPort); connectionChanged=false; }
                if(motionDirty) {
                    emu->UseExternalAccelerometer(motionEnabled);
                    if(motionEnabled) {
                        emu->SetExternalAcceleration(accelerationX,accelerationY,accelerationZ);
                        for(unsigned i=0;i<motionPulses;++i)emu->PulseExternalMotion();
                    }
                    motionDirty=false;motionPulses=0;
                }
            }
            for(const auto& [button,down]:commands) {
                if(down) emu->PressButton(static_cast<ButtonType>(button));
                else emu->ReleaseButton(static_cast<ButtonType>(button));
            }
            tcp.Poll([this](uint8_t byte){emu->ReceiveIR(byte);});
            if(checkpoint.exchange(false)) {
                if(tcp.RecentlyActive())checkpoint=true;
                else try{WearSave::Write(*emu,path);}catch(const std::exception& error){__android_log_print(ANDROID_LOG_ERROR,"PocketWalkerWear","Checkpoint failed: %s",error.what());}
            }
        });
        worker=std::thread([this]{
            // Prioritize the producer as well as the Java playback consumer.
            setpriority(PRIO_PROCESS,0,-4);
            emu->Start();
        });
    }
    void Stop() {
        stop=true; if(worker.joinable()) worker.join();
        // Avoid resuming with a held touch control after app lifecycle changes.
        for(auto button:{ButtonType::LEFT,ButtonType::CENTER,ButtonType::RIGHT}) emu->ReleaseButton(button);
    }
    ~Runtime() { Stop(); }
};
std::unique_ptr<Runtime> runtime;
}

extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_start(JNIEnv* env,jclass,jstring rom,jstring save) {
    try { if(runtime) throw std::runtime_error("Already running"); runtime=std::make_unique<Runtime>(String(env,rom),String(env,save)); }
    catch(const std::exception& error){Error(env,error);}
}
extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_stop(JNIEnv* env,jclass) {
    try {
        if(runtime) {
            runtime->Stop();
            try { WearSave::Write(*runtime->emu,runtime->path); }
            catch(...) { runtime.reset(); throw; }
            runtime.reset();
        }
    } catch(const std::exception& error){Error(env,error);}
}
extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_validateSave(JNIEnv* env,jclass,jstring path) {
    try { WearSave::Read(String(env,path)); } catch(const std::exception& error){Error(env,error);}
}
extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_button(JNIEnv*,jclass,jint button,jboolean down) {
    if(!runtime || (button!=1 && button!=4 && button!=16)) return;
    std::lock_guard lock(runtime->queueMutex);
    if(runtime->buttons.size()<128) runtime->buttons.emplace_back(button,down);
}
extern "C" JNIEXPORT jint JNICALL Java_org_jetzeto_pocketwalkerwear_Native_status(JNIEnv*,jclass) {return runtime?runtime->tcp.status.load():0;}
extern "C" JNIEXPORT jboolean JNICALL Java_org_jetzeto_pocketwalkerwear_Native_isRunning(JNIEnv*,jclass){return runtime!=nullptr;}
extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_checkpoint(JNIEnv*,jclass){if(runtime)runtime->checkpoint=true;}
extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_motion(JNIEnv*,jclass,jboolean enabled,jfloat x,jfloat y,jfloat z,jboolean pulse){
    if(!runtime)return;std::lock_guard lock(runtime->queueMutex);
    runtime->motionEnabled=enabled;runtime->accelerationX=x;runtime->accelerationY=y;runtime->accelerationZ=z;
    runtime->motionDirty=true;if(pulse && runtime->motionPulses<8)++runtime->motionPulses;
}
extern "C" JNIEXPORT jlong JNICALL Java_org_jetzeto_pocketwalkerwear_Native_accelerometerReads(JNIEnv*,jclass){return runtime?runtime->emu->ExternalAccelerometerReadCount():0;}
extern "C" JNIEXPORT jlongArray JNICALL Java_org_jetzeto_pocketwalkerwear_Native_audioStats(JNIEnv* env,jclass){
    auto result=env->NewLongArray(3);jlong values[3]{};
    if(runtime){auto stats=runtime->audio.Stats();for(int i=0;i<3;++i)values[i]=stats[i];}
    if(result)env->SetLongArrayRegion(result,0,3,values);return result;
}
extern "C" JNIEXPORT jshortArray JNICALL Java_org_jetzeto_pocketwalkerwear_Native_audio(JNIEnv* env,jclass) {
    if(!runtime)return env->NewShortArray(0);
    const auto samples=runtime->audio.Read(640);
    auto result=env->NewShortArray(samples.size());
    if(result && !samples.empty())env->SetShortArrayRegion(result,0,samples.size(),samples.data());
    return result;
}
extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_connect(JNIEnv* env,jclass,jstring host,jint port) {
    try {
        if(!runtime) throw std::runtime_error("Start the walker first");
        auto address=String(env,host); in_addr parsed{};
        if(!address.empty() && (inet_pton(AF_INET,address.c_str(),&parsed)!=1 || port<1 || port>65535))
            throw std::runtime_error("Enter a numeric IPv4 address and port 1–65535");
        std::lock_guard lock(runtime->queueMutex);
        runtime->pendingHost=address; runtime->pendingPort=port; runtime->pendingServer=false; runtime->connectionChanged=true;
    } catch(const std::exception& error){Error(env,error);}
}
extern "C" JNIEXPORT jintArray JNICALL Java_org_jetzeto_pocketwalkerwear_Native_frame(JNIEnv* env,jclass) {
    if(!runtime) return nullptr;
    auto draw=runtime->emu->GetDrawInfoSnapshot();
    constexpr jint palette[]={static_cast<jint>(0xffc6cabf),static_cast<jint>(0xff979d94),static_cast<jint>(0xff575b57),static_cast<jint>(0xff2d2f2d)};
    std::array<jint,96*64> frame{};
    for(int y=0;y<64;++y) for(int x=0;x<96;++x) {
        const int row=(y+draw.initial_display_line)%128, base=(row/8)*256+x*2,bit=row%8;
        const int shade=draw.power_save?0:(((draw.vram.Read8(base)>>bit)&1)<<1)|((draw.vram.Read8(base+1)>>bit)&1);
        frame[y*96+x]=palette[shade];
    }
    auto result=env->NewIntArray(frame.size()); if(result) env->SetIntArrayRegion(result,0,frame.size(),frame.data()); return result;
}

extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_host(JNIEnv* env,jclass,jint port) {
    try {
        if(!runtime)throw std::runtime_error("Start the walker first");
        if(port<1 || port>65535)throw std::runtime_error("Enter a port from 1 to 65535");
        std::lock_guard lock(runtime->queueMutex);
        runtime->pendingPort=port;runtime->pendingExpected="*";runtime->pendingServer=true;runtime->connectionChanged=true;
    }catch(const std::exception& error){Error(env,error);}
}

extern "C" JNIEXPORT void JNICALL Java_org_jetzeto_pocketwalkerwear_Native_hostPeer(JNIEnv* env,jclass,jint port,jstring expected) {
    try {
        if(!runtime)throw std::runtime_error("Start the walker first");
        auto address=String(env,expected);in_addr parsed{};
        if(port<1 || port>65535 || (!address.empty() && inet_pton(AF_INET,address.c_str(),&parsed)!=1))throw std::runtime_error("Invalid peer endpoint");
        std::lock_guard lock(runtime->queueMutex);
        runtime->pendingPort=port;runtime->pendingExpected=address;runtime->pendingServer=true;runtime->connectionChanged=true;
    }catch(const std::exception& error){Error(env,error);}
}
