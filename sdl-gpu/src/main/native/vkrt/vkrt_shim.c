// Stands in for the Vulkan loader (SDL_HINT_VULKAN_LIBRARY) and adds ray queries and a second queue to vkCreateDevice.
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#define EXPORT __declspec(dllexport)
typedef SRWLOCK Lock;
#define LOCK_INIT SRWLOCK_INIT
#define lock_acquire(lock) AcquireSRWLockExclusive(lock)
#define lock_release(lock) ReleaseSRWLockExclusive(lock)
#else
#include <pthread.h>
#define EXPORT __attribute__((visibility("default")))
typedef pthread_mutex_t Lock;
#define LOCK_INIT PTHREAD_MUTEX_INITIALIZER
#define lock_acquire(lock) pthread_mutex_lock(lock)
#define lock_release(lock) pthread_mutex_unlock(lock)
#endif

#define ABI_VERSION 1

typedef uint32_t VkBool32;
typedef int32_t VkResult;
typedef void *VkInstance;
typedef void *VkPhysicalDevice;
typedef void *VkDevice;
typedef void *VkQueue;
typedef void (*PFN_vkVoidFunction)(void);
typedef PFN_vkVoidFunction (*PFN_vkGetInstanceProcAddr)(VkInstance, const char *);
typedef PFN_vkVoidFunction (*PFN_vkGetDeviceProcAddr)(VkDevice, const char *);

enum {
    STYPE_VULKAN_1_2_FEATURES = 51,
    STYPE_FEATURES_2 = 1000059000,
    STYPE_ACCELERATION_STRUCTURE_FEATURES = 1000150013,
    STYPE_BUFFER_DEVICE_ADDRESS_FEATURES = 1000257000,
    STYPE_RAY_QUERY_FEATURES = 1000348013,
};

// index of bufferDeviceAddress in VkPhysicalDeviceVulkan12Features
#define V12_BUFFER_DEVICE_ADDRESS 38

typedef struct Chain {
    int32_t sType;
    const struct Chain *pNext;
} Chain;

typedef struct {
    int32_t sType;
    const void *pNext;
    uint32_t flags;
    uint32_t queueFamilyIndex;
    uint32_t queueCount;
    const float *pQueuePriorities;
} VkDeviceQueueCreateInfo;

typedef struct {
    int32_t sType;
    const void *pNext;
    uint32_t flags;
    uint32_t queueCreateInfoCount;
    const VkDeviceQueueCreateInfo *pQueueCreateInfos;
    uint32_t enabledLayerCount;
    const char *const *ppEnabledLayerNames;
    uint32_t enabledExtensionCount;
    const char *const *ppEnabledExtensionNames;
    const void *pEnabledFeatures;
} VkDeviceCreateInfo;

typedef struct {
    uint32_t queueFlags;
    uint32_t queueCount;
    uint32_t timestampValidBits;
    uint32_t minImageTransferGranularity[3];
} VkQueueFamilyProperties;

typedef struct {
    char extensionName[256];
    uint32_t specVersion;
} VkExtensionProperties;

typedef struct {
    int32_t sType;
    const void *pNext;
    VkBool32 accelerationStructure;
    VkBool32 accelerationStructureCaptureReplay;
    VkBool32 accelerationStructureIndirectBuild;
    VkBool32 accelerationStructureHostCommands;
    VkBool32 descriptorBindingAccelerationStructureUpdateAfterBind;
} AccelerationStructureFeatures;

typedef struct {
    int32_t sType;
    const void *pNext;
    VkBool32 rayQuery;
} RayQueryFeatures;

typedef struct {
    int32_t sType;
    const void *pNext;
    VkBool32 features[55];
} Features2;

typedef VkResult (*PFN_vkCreateInstance)(const void *, const void *, VkInstance *);
typedef VkResult (*PFN_vkEnumeratePhysicalDevices)(VkInstance, uint32_t *, VkPhysicalDevice *);
typedef VkResult (*PFN_vkCreateDevice)(VkPhysicalDevice, const VkDeviceCreateInfo *, const void *, VkDevice *);
typedef VkResult (*PFN_vkEnumerateDeviceExtensionProperties)(VkPhysicalDevice, const char *, uint32_t *, VkExtensionProperties *);
typedef void (*PFN_vkGetPhysicalDeviceQueueFamilyProperties)(VkPhysicalDevice, uint32_t *, VkQueueFamilyProperties *);
typedef void (*PFN_vkGetPhysicalDeviceFeatures2)(VkPhysicalDevice, void *);
typedef VkResult (*PFN_vkDeviceWaitIdle)(VkDevice);
typedef VkResult (*PFN_vkQueueWaitIdle)(VkQueue);
typedef VkResult (*PFN_vkQueueSubmit)(VkQueue, uint32_t, const void *, uint64_t);
typedef VkResult (*PFN_vkQueuePresentKHR)(VkQueue, const void *);

enum {
    STATUS_NONE = 0,
    STATUS_ON = 1,
    STATUS_DISABLED = 2,
    STATUS_NO_INSTANCE = 3,
    STATUS_NO_EXTENSION = 4,
    STATUS_NO_BUFFER_DEVICE_ADDRESS = 5,
    STATUS_NO_FEATURE = 6,
    STATUS_REFUSED = 7,
    STATUS_FAILED = 8,
};

#define RT_EXTENSION_COUNT 3
static const char *const RT_EXTENSIONS[RT_EXTENSION_COUNT] = {
    "VK_KHR_acceleration_structure",
    "VK_KHR_ray_query",
    "VK_KHR_deferred_host_operations",
};

#define MAX_PHYSICAL_DEVICES 32

static Lock g_state_lock = LOCK_INIT;
static Lock g_queue_lock = LOCK_INIT;

static PFN_vkGetInstanceProcAddr g_real_gipa;
static PFN_vkCreateInstance g_real_create_instance;
static PFN_vkEnumeratePhysicalDevices g_real_enumerate;
static PFN_vkCreateDevice g_real_create_device;
static PFN_vkGetDeviceProcAddr g_real_gdpa;

static int g_enabled = 1;
static VkInstance g_last_instance;
static struct {
    VkPhysicalDevice physical_device;
    VkInstance instance;
} g_owners[MAX_PHYSICAL_DEVICES];
static uint32_t g_owner_count;
static uint32_t g_owner_next;

static struct {
    uint64_t seen;
    int status;
    VkInstance instance;
    VkPhysicalDevice physical_device;
    VkDevice device;
    uint32_t queue_family;
    uint32_t queue_count;
} g_device;

static PFN_vkDeviceWaitIdle g_real_wait_idle;
static PFN_vkQueueWaitIdle g_real_queue_wait_idle;
static PFN_vkQueueSubmit g_real_queue_submit;
static PFN_vkQueuePresentKHR g_real_queue_present;

static const Chain *find_struct(const void *chain, int32_t type) {
    for (const Chain *s = chain; s; s = s->pNext) {
        if (s->sType == type) return s;
    }
    return NULL;
}

static VkBool32 feature_bit(const Chain *s, uint32_t index) {
    return s ? ((const VkBool32 *)(s + 1))[index] : 0;
}

static VkInstance owner_of(VkPhysicalDevice physical_device) {
    VkInstance instance = NULL;
    lock_acquire(&g_state_lock);
    for (uint32_t i = 0; i < g_owner_count; i++) {
        if (g_owners[i].physical_device == physical_device) instance = g_owners[i].instance;
    }
    if (!instance) instance = g_last_instance;
    lock_release(&g_state_lock);
    return instance;
}

static VkResult shim_create_instance(const void *info, const void *alloc, VkInstance *out) {
    VkResult r = g_real_create_instance(info, alloc, out);
    if (r == 0) {
        lock_acquire(&g_state_lock);
        g_last_instance = *out;
        lock_release(&g_state_lock);
    }
    return r;
}

static VkResult shim_enumerate(VkInstance instance, uint32_t *count, VkPhysicalDevice *devices) {
    VkResult r = g_real_enumerate(instance, count, devices);
    if (r >= 0 && devices && count) {
        lock_acquire(&g_state_lock);
        for (uint32_t d = 0; d < *count; d++) {
            uint32_t slot = g_owner_count;
            for (uint32_t i = 0; i < g_owner_count; i++) {
                if (g_owners[i].physical_device == devices[d]) slot = i;
            }
            if (slot == MAX_PHYSICAL_DEVICES) slot = g_owner_next++ % MAX_PHYSICAL_DEVICES;
            else if (slot == g_owner_count) g_owner_count++;
            g_owners[slot].physical_device = devices[d];
            g_owners[slot].instance = instance;
        }
        lock_release(&g_state_lock);
    }
    return r;
}

static int inspect(VkInstance instance, VkPhysicalDevice pd, const VkDeviceCreateInfo *info, int *spare_queue) {
    *spare_queue = 0;
    if (!instance) return STATUS_NO_INSTANCE;
    PFN_vkEnumerateDeviceExtensionProperties enumerate_extensions =
        (PFN_vkEnumerateDeviceExtensionProperties)g_real_gipa(instance, "vkEnumerateDeviceExtensionProperties");
    PFN_vkGetPhysicalDeviceQueueFamilyProperties queue_families =
        (PFN_vkGetPhysicalDeviceQueueFamilyProperties)g_real_gipa(instance, "vkGetPhysicalDeviceQueueFamilyProperties");
    PFN_vkGetPhysicalDeviceFeatures2 features2 =
        (PFN_vkGetPhysicalDeviceFeatures2)g_real_gipa(instance, "vkGetPhysicalDeviceFeatures2");
    if (!enumerate_extensions || !queue_families || !features2) return STATUS_NO_INSTANCE;

    if (!feature_bit(find_struct(info->pNext, STYPE_VULKAN_1_2_FEATURES), V12_BUFFER_DEVICE_ADDRESS)
        && !feature_bit(find_struct(info->pNext, STYPE_BUFFER_DEVICE_ADDRESS_FEATURES), 0)) {
        return STATUS_NO_BUFFER_DEVICE_ADDRESS;
    }

    uint32_t count = 0;
    if (enumerate_extensions(pd, NULL, &count, NULL) < 0 || count == 0) return STATUS_NO_EXTENSION;
    VkExtensionProperties *available = malloc((size_t)count * sizeof *available);
    if (!available) return STATUS_NO_EXTENSION;
    int found = 0;
    if (enumerate_extensions(pd, NULL, &count, available) >= 0) {
        for (int e = 0; e < RT_EXTENSION_COUNT; e++) {
            for (uint32_t i = 0; i < count; i++) {
                if (!strcmp(available[i].extensionName, RT_EXTENSIONS[e])) {
                    found++;
                    break;
                }
            }
        }
    }
    free(available);
    if (found != RT_EXTENSION_COUNT) return STATUS_NO_EXTENSION;

    RayQueryFeatures rq = {.sType = STYPE_RAY_QUERY_FEATURES};
    AccelerationStructureFeatures as = {.sType = STYPE_ACCELERATION_STRUCTURE_FEATURES, .pNext = &rq};
    Features2 supported = {.sType = STYPE_FEATURES_2, .pNext = &as};
    features2(pd, &supported);
    if (!as.accelerationStructure || !rq.rayQuery) return STATUS_NO_FEATURE;

    if (info->queueCreateInfoCount == 1 && info->pQueueCreateInfos[0].queueCount == 1) {
        uint32_t family = info->pQueueCreateInfos[0].queueFamilyIndex;
        uint32_t families = 0;
        queue_families(pd, &families, NULL);
        VkQueueFamilyProperties *props = families ? malloc((size_t)families * sizeof *props) : NULL;
        if (props) {
            queue_families(pd, &families, props);
            if (family < families && props[family].queueCount >= 2) *spare_queue = 1;
            free(props);
        }
    }
    return STATUS_ON;
}

static VkResult create_with_ray_queries(VkPhysicalDevice pd, const VkDeviceCreateInfo *info, const void *alloc, VkDevice *out, int spare_queue) {
    VkDeviceCreateInfo copy = *info;

    const char **names = malloc(((size_t)info->enabledExtensionCount + RT_EXTENSION_COUNT) * sizeof *names);
    if (!names) return -1;
    uint32_t n = 0;
    for (uint32_t i = 0; i < info->enabledExtensionCount; i++) names[n++] = info->ppEnabledExtensionNames[i];
    for (int e = 0; e < RT_EXTENSION_COUNT; e++) {
        int present = 0;
        for (uint32_t i = 0; i < n; i++) present |= !strcmp(names[i], RT_EXTENSIONS[e]);
        if (!present) names[n++] = RT_EXTENSIONS[e];
    }
    copy.enabledExtensionCount = n;
    copy.ppEnabledExtensionNames = names;

    RayQueryFeatures rq = {.sType = STYPE_RAY_QUERY_FEATURES, .rayQuery = 1};
    AccelerationStructureFeatures as = {.sType = STYPE_ACCELERATION_STRUCTURE_FEATURES, .accelerationStructure = 1};
    if (!find_struct(copy.pNext, STYPE_RAY_QUERY_FEATURES)) {
        rq.pNext = copy.pNext;
        copy.pNext = &rq;
    }
    if (!find_struct(copy.pNext, STYPE_ACCELERATION_STRUCTURE_FEATURES)) {
        as.pNext = copy.pNext;
        copy.pNext = &as;
    }

    VkDeviceQueueCreateInfo queue;
    const float priorities[2] = {1.0f, 1.0f};
    if (spare_queue) {
        queue = info->pQueueCreateInfos[0];
        queue.queueCount = 2;
        queue.pQueuePriorities = priorities;
        copy.pQueueCreateInfos = &queue;
    }

    VkResult r = g_real_create_device(pd, &copy, alloc, out);
    free(names);
    return r;
}

static VkResult shim_create_device(VkPhysicalDevice pd, const VkDeviceCreateInfo *info, const void *alloc, VkDevice *out) {
    lock_acquire(&g_state_lock);
    int enabled = g_enabled;
    lock_release(&g_state_lock);

    VkInstance instance = owner_of(pd);
    int spare_queue = 0;
    int status = enabled ? inspect(instance, pd, info, &spare_queue) : STATUS_DISABLED;

    VkResult r = -1;
    if (status == STATUS_ON) {
        r = create_with_ray_queries(pd, info, alloc, out, spare_queue);
        if (r != 0) status = STATUS_REFUSED;
    }
    if (status != STATUS_ON) {
        spare_queue = 0;
        r = g_real_create_device(pd, info, alloc, out);
        if (r != 0) status = STATUS_FAILED;
    }

    lock_acquire(&g_state_lock);
    g_device.seen++;
    g_device.status = status;
    g_device.instance = instance;
    g_device.physical_device = pd;
    g_device.device = r == 0 ? *out : NULL;
    g_device.queue_family = info->queueCreateInfoCount ? info->pQueueCreateInfos[0].queueFamilyIndex : 0;
    g_device.queue_count = spare_queue ? 2 : 1;
    lock_release(&g_state_lock);
    return r;
}

static VkResult shim_wait_idle(VkDevice device) {
    lock_acquire(&g_queue_lock);
    VkResult r = g_real_wait_idle(device);
    lock_release(&g_queue_lock);
    return r;
}

static VkResult shim_queue_wait_idle(VkQueue queue) {
    lock_acquire(&g_queue_lock);
    VkResult r = g_real_queue_wait_idle(queue);
    lock_release(&g_queue_lock);
    return r;
}

static VkResult shim_queue_submit(VkQueue queue, uint32_t count, const void *submits, uint64_t fence) {
    lock_acquire(&g_queue_lock);
    VkResult r = g_real_queue_submit(queue, count, submits, fence);
    lock_release(&g_queue_lock);
    return r;
}

static VkResult shim_queue_present(VkQueue queue, const void *info) {
    lock_acquire(&g_queue_lock);
    VkResult r = g_real_queue_present(queue, info);
    lock_release(&g_queue_lock);
    return r;
}

// SDL's idle waits, submits and presents must not overlap ours
static PFN_vkVoidFunction shim_gdpa(VkDevice device, const char *name) {
    PFN_vkVoidFunction f = g_real_gdpa(device, name);
    if (!f) return NULL;
    PFN_vkVoidFunction wrapped = f;
    lock_acquire(&g_state_lock);
    if (device == g_device.device && g_device.status == STATUS_ON) {
        if (!strcmp(name, "vkDeviceWaitIdle")) {
            g_real_wait_idle = (PFN_vkDeviceWaitIdle)f;
            wrapped = (PFN_vkVoidFunction)shim_wait_idle;
        } else if (!strcmp(name, "vkQueueWaitIdle")) {
            g_real_queue_wait_idle = (PFN_vkQueueWaitIdle)f;
            wrapped = (PFN_vkVoidFunction)shim_queue_wait_idle;
        } else if (!strcmp(name, "vkQueueSubmit")) {
            g_real_queue_submit = (PFN_vkQueueSubmit)f;
            wrapped = (PFN_vkVoidFunction)shim_queue_submit;
        } else if (!strcmp(name, "vkQueuePresentKHR")) {
            g_real_queue_present = (PFN_vkQueuePresentKHR)f;
            wrapped = (PFN_vkVoidFunction)shim_queue_present;
        }
    }
    lock_release(&g_state_lock);
    return wrapped;
}

EXPORT PFN_vkVoidFunction vkGetInstanceProcAddr(VkInstance instance, const char *name) {
    if (!g_real_gipa) return NULL;
    PFN_vkVoidFunction f = g_real_gipa(instance, name);
    if (!f) return NULL;
    PFN_vkVoidFunction wrapped = f;
    lock_acquire(&g_state_lock);
    if (!strcmp(name, "vkCreateInstance")) {
        g_real_create_instance = (PFN_vkCreateInstance)f;
        wrapped = (PFN_vkVoidFunction)shim_create_instance;
    } else if (!strcmp(name, "vkEnumeratePhysicalDevices")) {
        g_real_enumerate = (PFN_vkEnumeratePhysicalDevices)f;
        wrapped = (PFN_vkVoidFunction)shim_enumerate;
    } else if (!strcmp(name, "vkCreateDevice")) {
        g_real_create_device = (PFN_vkCreateDevice)f;
        wrapped = (PFN_vkVoidFunction)shim_create_device;
    } else if (!strcmp(name, "vkGetDeviceProcAddr")) {
        g_real_gdpa = (PFN_vkGetDeviceProcAddr)f;
        wrapped = (PFN_vkVoidFunction)shim_gdpa;
    }
    lock_release(&g_state_lock);
    return wrapped;
}

// Call before SDL loads this library
EXPORT void angelica_vkrt_init(void *real_get_instance_proc_addr) {
    g_real_gipa = (PFN_vkGetInstanceProcAddr)real_get_instance_proc_addr;
}

EXPORT void angelica_vkrt_enable(int enabled) {
    lock_acquire(&g_state_lock);
    g_enabled = enabled;
    lock_release(&g_state_lock);
}

// ABI version, devices seen, status, instance, physical device, device, queue family, queue count (1 = shared with SDL)
EXPORT void angelica_vkrt_info(uint64_t *out) {
    lock_acquire(&g_state_lock);
    out[0] = ABI_VERSION;
    out[1] = g_device.seen;
    out[2] = (uint64_t)g_device.status;
    out[3] = (uint64_t)(uintptr_t)g_device.instance;
    out[4] = (uint64_t)(uintptr_t)g_device.physical_device;
    out[5] = (uint64_t)(uintptr_t)g_device.device;
    out[6] = g_device.queue_family;
    out[7] = g_device.queue_count;
    lock_release(&g_state_lock);
}

EXPORT void angelica_vkrt_lock(void) {
    lock_acquire(&g_queue_lock);
}

EXPORT void angelica_vkrt_unlock(void) {
    lock_release(&g_queue_lock);
}
