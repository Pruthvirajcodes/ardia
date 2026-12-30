#ifndef ARDIA_CORE_RENDERER_AC_RENDER_THREAD_OBSERVER_H_
#define ARDIA_CORE_RENDERER_AC_RENDER_THREAD_OBSERVER_H_

#include <stddef.h>
#include <stdint.h>

#include <atomic>
#include <string>
#include <utility>

#include "ardia/core/mojom/ardiacore.mojom.h"
#include "base/functional/bind.h"
#include "base/location.h"
#include "base/memory/discardable_memory_allocator.h"
#include "base/no_destructor.h"
#include "base/task/task_traits.h"
#include "base/task/thread_pool.h"
#include "build/build_config.h"
#include "content/public/renderer/render_thread_observer.h"
#include "mojo/public/cpp/bindings/associated_receiver_set.h"
#include "partition_alloc/buildflags.h"
#include "third_party/blink/public/common/associated_interfaces/associated_interface_registry.h"
#include "third_party/blink/public/web/web_script_source.h"
#include "third_party/skia/include/core/SkGraphics.h"
#include "url/gurl.h"

#if PA_BUILDFLAG(USE_PARTITION_ALLOC)
#include "partition_alloc/memory_reclaimer.h"
#endif

#if BUILDFLAG(IS_MAC)
#include <malloc/malloc.h>
#endif

namespace ardiacore {

class ACRenderThreadObserver : public content::RenderThreadObserver,
                               public mojom::ACRendererConfig {
 public:
  void RegisterMojoInterfaces(
      blink::AssociatedInterfaceRegistry* associated_interfaces) override {
    associated_interfaces->AddInterface<mojom::ACRendererConfig>(
        base::BindRepeating(&ACRenderThreadObserver::Bind,
                            base::Unretained(this)));
  }
  void UnregisterMojoInterfaces(
      blink::AssociatedInterfaceRegistry* associated_interfaces) override {
    associated_interfaces->RemoveInterface(mojom::ACRendererConfig::Name_);
  }

  static const blink::WebScriptSource& PageScript() {
    return ScriptSource();
  }

  void SetPageScript(const std::string& script) override {
    ScriptSource().code = blink::WebString::FromUtf8(script);
  }

  static void CancelPendingTrim() {
    active_trim_.store(0);
  }

  void ReleaseFreeDiscardableMemory() override {
    SkGraphics::PurgeResourceCache();
    if (base::DiscardableMemoryAllocator::HasInstance()) {
      base::DiscardableMemoryAllocator::GetInstance()->ReleaseFreeMemory();
    }
    if (active_trim_.load()) {
      return;
    }
    const uint64_t generation = ++next_trim_;
    active_trim_.store(generation);
    if (!base::ThreadPool::PostTask(
            FROM_HERE,
            {base::TaskPriority::BEST_EFFORT,
             base::TaskShutdownBehavior::SKIP_ON_SHUTDOWN},
            base::BindOnce(&ACRenderThreadObserver::TrimAllocatorMemory,
                           generation))) {
      FinishTrim(generation);
    }
  }

 private:
  static void FinishTrim(uint64_t generation) {
    active_trim_.compare_exchange_strong(generation, 0);
  }

  static void TrimAllocatorMemory(uint64_t generation) {
#if PA_BUILDFLAG(USE_PARTITION_ALLOC)
    if (active_trim_.load() != generation) {
      return;
    }
    ::partition_alloc::MemoryReclaimer::Instance()->ReclaimAll();
#endif
#if BUILDFLAG(IS_MAC)
    if (active_trim_.load() != generation) {
      return;
    }
    constexpr size_t kBoundedPressureReliefGoal = 16u << 20;
    malloc_zone_pressure_relief(nullptr, kBoundedPressureReliefGoal);
#endif
    FinishTrim(generation);
  }

  static blink::WebScriptSource& ScriptSource() {
    static base::NoDestructor<blink::WebScriptSource> script(
        blink::WebString(), blink::WebURL(GURL("ardia://page-script")));
    return *script;
  }

  void Bind(mojo::PendingAssociatedReceiver<mojom::ACRendererConfig> receiver) {
    receivers_.Add(this, std::move(receiver));
  }

  inline static uint64_t next_trim_ = 0;
  inline static std::atomic<uint64_t> active_trim_{0};
  mojo::AssociatedReceiverSet<mojom::ACRendererConfig> receivers_;
};

}

#endif
