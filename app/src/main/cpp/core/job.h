#pragma once
#include <atomic>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>

namespace pe {

// Cooperative cancellation + progress plumbing shared by all long-running
// engine operations. No operation is allowed to ignore checkpoints.
struct JobState {
    std::atomic<bool> cancelRequested{false};
};

class JobRegistry {
public:
    static std::shared_ptr<JobState> create(const std::string& id) {
        std::lock_guard<std::mutex> lock(mutex());
        auto state = std::make_shared<JobState>();
        map()[id] = state;
        return state;
    }
    static void remove(const std::string& id) {
        std::lock_guard<std::mutex> lock(mutex());
        map().erase(id);
    }
    static bool cancel(const std::string& id) {
        std::lock_guard<std::mutex> lock(mutex());
        auto it = map().find(id);
        if (it == map().end()) return false;
        if (auto s = it->second.lock()) {
            s->cancelRequested.store(true);
            return true;
        }
        return false;
    }

private:
    static std::mutex& mutex() {
        static std::mutex m;
        return m;
    }
    static std::unordered_map<std::string, std::weak_ptr<JobState>>& map() {
        static std::unordered_map<std::string, std::weak_ptr<JobState>> m;
        return m;
    }
};

class JobContext {
public:
    JobContext(std::string id, std::shared_ptr<JobState> state,
               std::function<void(const std::string&, long long, long long)> progress)
        : id_(std::move(id)), state_(std::move(state)), progress_(std::move(progress)) {}

    ~JobContext() { JobRegistry::remove(id_); }

    const std::string& id() const { return id_; }

    bool cancelled() const { return !state_ || state_->cancelRequested.load(); }

    void report(const char* stage, long long done, long long total) const {
        if (progress_ && !cancelled()) progress_(stage, done, total);
    }

private:
    std::string id_;
    std::shared_ptr<JobState> state_;
    std::function<void(const std::string&, long long, long long)> progress_;
};

}  // namespace pe
