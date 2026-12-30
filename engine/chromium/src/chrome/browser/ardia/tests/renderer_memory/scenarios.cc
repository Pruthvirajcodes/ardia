#include "fake_chromium.h"

#include <cstdio>
#include <latch>
#include <utility>

#include "ardia/core/renderer/ac_render_thread_observer.h"
#include "chrome/browser/ardia/ac_memory_mac.h"

namespace {

base::OnceClosure TakeTask() {
  assert(!fake::tasks.empty());
  base::OnceClosure work = std::exchange(fake::tasks.front(), {});
  fake::tasks.erase(fake::tasks.begin());
  return work;
}

void RunWorker(bool discardable) {
  std::vector<std::string> expected_main = {"skia"};
  if (discardable) {
    expected_main.emplace_back("discardable");
  }
  assert(fake::calls == expected_main);
  assert(fake::tasks.size() == 1);
  base::OnceClosure work = TakeTask();
  std::thread worker(std::move(work));
  worker.join();
  std::vector<std::string> expected = expected_main;
#if PA_BUILDFLAG(USE_PARTITION_ALLOC)
  expected.emplace_back("partition_alloc");
#endif
  expected.emplace_back("malloc");
  assert(fake::calls == expected);
  fake::calls.clear();
}

void OnlyIdleRenderersAreAsked() {
  using Priority = base::Process::Priority;
  using Host = content::RenderProcessHost;
  BrowserProcess browser;
  ardiacore::ACRenderThreadObserver observer;
  IPC::ChannelProxy channel{&observer};
  Host host{true, true, 0, Priority::kBestEffort, &channel};
  Host::hosts = {&host};
  ardia::ScheduleMacCacheTrim();
  g_browser_process = &browser;
  browser.shutting_down = true;
  ardia::ScheduleMacCacheTrim();
  assert(channel.requests == 0 && fake::tasks.empty());
  browser.shutting_down = false;

  Host disconnected{true, true, 0, Priority::kBestEffort, nullptr};
  Host::hosts = {&disconnected, &host};
  for (bool live : {false, true}) {
    for (bool ready : {false, true}) {
      for (size_t visible : {size_t{0}, size_t{1}, size_t{2}}) {
        for (auto priority : {Priority::kUserBlocking, Priority::kUserVisible,
                              Priority::kBestEffort}) {
          host = {live, ready, visible, priority, &channel};
          channel.requests = 0;
          ardia::ScheduleMacCacheTrim();
          const bool eligible =
              live && ready && !visible && priority == Priority::kBestEffort;
          assert(channel.requests == (eligible ? 1 : 0));
          assert(!fake::tasks.empty() == eligible);
          if (eligible) {
            RunWorker(true);
          }
        }
      }
    }
  }
  Host::hosts.clear();
  g_browser_process = nullptr;
}

void RepeatedRequestsShareOneWorkerTask() {
  ardiacore::ACRenderThreadObserver observer;
  fake::accept_tasks = false;
  observer.ReleaseFreeDiscardableMemory();
  assert(fake::tasks.empty());
  fake::calls.clear();
  fake::accept_tasks = true;
  observer.ReleaseFreeDiscardableMemory();
  observer.ReleaseFreeDiscardableMemory();
  assert(fake::tasks.size() == 1);
  assert(fake::calls == std::vector<std::string>({"skia", "skia"}));
  fake::calls.clear();
  base::OnceClosure work = TakeTask();
  std::thread worker(std::move(work));
  worker.join();
  std::vector<std::string> expected;
#if PA_BUILDFLAG(USE_PARTITION_ALLOC)
  expected.emplace_back("partition_alloc");
#endif
  expected.emplace_back("malloc");
  assert(fake::calls == expected);
  fake::calls.clear();
}

void RequestsDuringReclamation() {
  ardiacore::ACRenderThreadObserver observer;
  for (bool foreground : {false, true}) {
    for (bool request : {false, true}) {
      std::latch started(1);
      std::latch resume(1);
      fake::during_reclaim = [&] {
        started.count_down();
        resume.wait();
      };
      observer.ReleaseFreeDiscardableMemory();
      fake::calls.clear();
      std::thread worker(TakeTask());
      started.wait();
      if (foreground) {
        ardiacore::ACRenderThreadObserver::CancelPendingTrim();
      }
      if (request) {
        observer.ReleaseFreeDiscardableMemory();
      }
      resume.count_down();
      worker.join();
      const bool new_generation = foreground && request;
      assert(fake::tasks.size() == (new_generation ? 1u : 0u));
#if PA_BUILDFLAG(USE_PARTITION_ALLOC)
      assert((fake::calls.back() == "malloc") == !foreground);
#endif
      if (new_generation) {
        fake::calls.erase(fake::calls.begin());
      } else {
        fake::calls.clear();
        observer.ReleaseFreeDiscardableMemory();
      }
      RunWorker(false);
    }
  }
}

void ForegroundCancelsQueuedWorkerAndAllowsNextGeneration() {
  ardiacore::ACRenderThreadObserver observer;
  observer.ReleaseFreeDiscardableMemory();
  assert(fake::tasks.size() == 1);
  fake::calls.clear();

  ardiacore::ACRenderThreadObserver::CancelPendingTrim();
  base::OnceClosure cancelled = TakeTask();
  std::thread worker1(std::move(cancelled));
  worker1.join();
  assert(fake::calls.empty());

  observer.ReleaseFreeDiscardableMemory();
  ardiacore::ACRenderThreadObserver::CancelPendingTrim();
  observer.ReleaseFreeDiscardableMemory();
  assert(fake::tasks.size() == 2);
  fake::calls.clear();

  base::OnceClosure stale = TakeTask();
  std::thread stale_worker(std::move(stale));
  stale_worker.join();
  assert(fake::calls.empty());

  base::OnceClosure fresh = TakeTask();
  std::thread fresh_worker(std::move(fresh));
  fresh_worker.join();
  std::vector<std::string> expected;
#if PA_BUILDFLAG(USE_PARTITION_ALLOC)
  expected.emplace_back("partition_alloc");
#endif
  expected.emplace_back("malloc");
  assert(fake::calls == expected);
  fake::calls.clear();
}

}

int main() {
  OnlyIdleRenderersAreAsked();
  base::DiscardableMemoryAllocator::available = false;
  RepeatedRequestsShareOneWorkerTask();
  RequestsDuringReclamation();
  ForegroundCancelsQueuedWorkerAndAllowsNextGeneration();
  std::puts("renderer memory scenarios passed");
}
