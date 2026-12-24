#pragma once
#include <cmath>
#include <cstdio>
#include <sstream>
#include <string>
#include <vector>

namespace pe {

// Minimal dependency-free JSON writer. All output is valid UTF-8 JSON.
class Json {
public:
    Json() { out_.precision(6); }

    void beginObject() { comma(); out_ << '{'; push(true); }
    void endObject() { out_ << '}'; pop(); }
    void beginArray() { comma(); out_ << '['; push(true); }
    void endArray() { out_ << ']'; pop(); }

    Json& key(const char* k) {
        comma();
        writeString(k);
        out_ << ':';
        needComma_ = false;
        return *this;
    }

    Json& value(const char* s) { comma(); writeString(s); return *this; }
    Json& value(const std::string& s) { comma(); writeString(s); return *this; }
    Json& value(bool b) { comma(); out_ << (b ? "true" : "false"); return *this; }
    Json& value(double d) {
        comma();
        if (!std::isfinite(d)) {
            out_ << "null";
        } else {
            out_ << d;
        }
        return *this;
    }
    Json& value(long long v) { comma(); out_ << v; return *this; }
    Json& value(int v) { return value(static_cast<long long>(v)); }

    Json& field(const char* k, const char* v) { return key(k).value(v); }
    Json& field(const char* k, const std::string& v) { return key(k).value(v); }
    Json& field(const char* k, bool v) { return key(k).value(v); }
    Json& field(const char* k, double v) { return key(k).value(v); }
    Json& field(const char* k, long long v) { return key(k).value(v); }
    Json& field(const char* k, int v) { return key(k).value(v); }

    void raw(const std::string& j) { comma(); out_ << j; }
    void fieldRaw(const char* k, const std::string& j) { key(k); comma(); out_ << j; }

    std::string str() const { return out_.str(); }

private:
    void comma() {
        if (needComma_) out_ << ',';
        needComma_ = true;
    }
    void push(bool first) {
        first_.push_back(first);
        needComma_ = false;
    }
    void pop() {
        if (!first_.empty()) first_.pop_back();
        needComma_ = true;  // after a container, a following element needs a comma
        if (!first_.empty()) first_.back() = false;
    }
    void writeString(const std::string& s) {
        out_ << '"';
        for (unsigned char c : s) {
            switch (c) {
                case '"': out_ << "\\\""; break;
                case '\\': out_ << "\\\\"; break;
                case '\n': out_ << "\\n"; break;
                case '\r': out_ << "\\r"; break;
                case '\t': out_ << "\\t"; break;
                case '\b': out_ << "\\b"; break;
                case '\f': out_ << "\\f"; break;
                default:
                    if (c < 0x20) {
                        char buf[8];
                        std::snprintf(buf, sizeof buf, "\\u%04x", c);
                        out_ << buf;
                    } else {
                        out_ << static_cast<char>(c);
                    }
            }
        }
        out_ << '"';
    }

    std::ostringstream out_;
    std::vector<bool> first_;
    bool needComma_ = false;
};

inline std::string jsonString(const std::string& s) {
    Json j;
    j.value(s);
    return j.str();
}

inline std::string jsonNumber(double v) {
    Json j;
    j.value(v);
    return j.str();
}

}  // namespace pe
