// SPDX-License-Identifier: GPL-3.0-or-later
// PWSAV001 container format from ATEMVEGETA's Qt EmulatorContext.
#pragma once
#include <algorithm>
#include <array>
#include <cstdint>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <stdexcept>
#include <vector>
#include "core/pokewalker/pocketwalker.h"

namespace WearSave {
struct Data { EepromBuffer eeprom{}; std::string state, rtc; };
inline Data Read(const std::string& path) {
    std::ifstream file(path, std::ios::binary);
    if (!file) throw std::runtime_error("Cannot open save");
    Data data;
    const auto size=std::filesystem::file_size(path);
    if(size==data.eeprom.size()) {
        file.read(reinterpret_cast<char*>(data.eeprom.data()),data.eeprom.size());
        if(!file) throw std::runtime_error("Truncated EEPROM");
        return data;
    }
    if(size>64*1024*1024) throw std::runtime_error("Save is too large");
    char magic[8]; file.read(magic,8);
    if(!file || std::string(magic,8)!="PWSAV001") throw std::runtime_error("Choose a .pwsav or 64 KiB EEPROM save");
    bool eeprom=false;
    while(file.peek()!=EOF) {
        char id[4]; uint64_t count=0;
        file.read(id,4); file.read(reinterpret_cast<char*>(&count),8);
        if(!file || count>64*1024*1024 || count>size) throw std::runtime_error("Invalid save chunk");
        std::string bytes(count,'\0'); file.read(bytes.data(),count);
        if(!file) throw std::runtime_error("Truncated save chunk");
        const std::string key(id,4);
        if(key=="EEP1") {
            if(bytes.size()!=data.eeprom.size()) throw std::runtime_error("Invalid EEPROM length");
            std::copy(bytes.begin(),bytes.end(),data.eeprom.begin()); eeprom=true;
        } else if(key=="STA1") data.state=std::move(bytes);
        else if(key=="RTC1") data.rtc=std::move(bytes);
    }
    if(!eeprom) throw std::runtime_error("Save has no EEPROM");
    return data;
}
inline void Load(PocketWalker& emu,const std::string& path) {
    const auto data=Read(path);
    emu.SetEepromBuffer(data.eeprom);
    if(!data.state.empty()) {
        if(data.state.size()<44+data.eeprom.size() ||
           !std::equal(data.eeprom.begin(),data.eeprom.end(),reinterpret_cast<const uint8_t*>(data.state.data()+44)))
            throw std::runtime_error("Save runtime state does not match its EEPROM");
        std::istringstream stream(data.state,std::ios::binary);
        if(!emu.LoadEmulatorState(stream)) throw std::runtime_error("Unsupported PocketWalker runtime save version");
    }
    if(!data.rtc.empty()) {
        std::istringstream stream(data.rtc,std::ios::binary);
        emu.LoadRtcState(stream,std::filesystem::path(path).parent_path());
        emu.PrepareRtcCatchUp();
    }
}
inline void Chunk(std::ostream& file,const char* id,const std::string& bytes) {
    const uint64_t count=bytes.size(); file.write(id,4);
    file.write(reinterpret_cast<const char*>(&count),8); file.write(bytes.data(),bytes.size());
}
inline void Write(const PocketWalker& emu,const std::string& path) {
    std::ostringstream state(std::ios::binary),rtc(std::ios::binary);
    emu.SaveEmulatorState(state);
    emu.SaveRtcState(rtc,std::filesystem::path(path).parent_path());
    const auto eeprom=emu.GetEepromBuffer();
    const std::string temp=path+".tmp";
    std::ofstream file(temp,std::ios::binary|std::ios::trunc);
    file.write("PWSAV001",8);
    Chunk(file,"EEP1",std::string(reinterpret_cast<const char*>(eeprom.data()),eeprom.size()));
    Chunk(file,"STA1",state.str()); Chunk(file,"RTC1",rtc.str()); file.flush();
    if(!file) throw std::runtime_error("Cannot write save; previous save retained");
    file.close();
    std::filesystem::rename(temp,path);
}
}
