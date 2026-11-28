// SPDX-License-Identifier: GPL-3.0-or-later
// Band-limited square-wave/fade synthesis follows upstream desktop QtAudioSystem.
#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <mutex>
#include <vector>
#include "core/pokewalker/peripherals/buzzer/buzzer.h"
class BuzzerAudio {
    std::array<int16_t,9600> samples{};
    uint64_t produced=0,dropped=0;
    size_t head=0,count=0;
    float phase=0,frequency=0;
    std::array<float,2049> waveform{};
    int cachedHarmonics=-1;
    float Wave(float position,int harmonics) {
        // Cache one band-limited period instead of evaluating many sine
        // functions for each of 32,000 samples per second.
        if(harmonics!=cachedHarmonics) {
            for(size_t i=0;i<waveform.size();++i) {
                float value=0;
                for(int harmonic=1;harmonic<=harmonics;harmonic+=2)
                    value+=std::sin(6.283185307179586f*harmonic*i/2048.0f)/harmonic;
                waveform[i]=value*1.273239544735163f;
            }
            cachedHarmonics=harmonics;
        }
        const float index=position*2048;
        const auto lower=static_cast<size_t>(index);
        return waveform[lower]+(waveform[lower+1]-waveform[lower])*(index-lower);
    }
    int fade=0;
    bool playing=false;
    std::mutex mutex;
public:
    void Push(BuzzerInformation info) {
        const bool active=std::isfinite(info.frequency) && info.frequency>=120 && info.frequency<16000;
        if(active && !playing){playing=true;fade=0;frequency=info.frequency;}
        else if(!active && playing){playing=false;fade=96;}
        else if(active)frequency=info.frequency;
        float raw=0;
        if(frequency>=120 && (playing || fade>0)) {
            float amplitude=info.is_full_volume?8192.0f:4096.0f;
            const int harmonics=static_cast<int>(std::floor(16000.0f/frequency));
            raw=Wave(phase,harmonics)*amplitude;
            if(playing && fade<96){float scale=fade/96.0f;raw*=scale*scale;++fade;}
            else if(!playing && fade>0){float scale=fade/96.0f;raw*=scale*scale;--fade;}
        }
        phase+=frequency/32000.0f;phase-=std::floor(phase);
        const int16_t sample=static_cast<int16_t>(std::clamp(raw,-32768.0f,32767.0f));
        std::lock_guard lock(mutex);
        ++produced;
        if(count==samples.size()){head=(head+1)%samples.size();--count;++dropped;}
        samples[(head+count)%samples.size()]=sample;++count;
    }
    std::vector<int16_t> Read(size_t maximum) {
        std::lock_guard lock(mutex);size_t size=std::min(maximum,count);
        std::vector<int16_t> result(size);
        for(size_t i=0;i<size;i++)result[i]=samples[(head+i)%samples.size()];
        head=(head+size)%samples.size();count-=size;return result;
    }
    std::array<uint64_t,3> Stats(){std::lock_guard lock(mutex);return {produced,dropped,count};}
};
