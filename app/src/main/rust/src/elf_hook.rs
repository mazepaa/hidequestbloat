//! Android ELF relocation hook for libshell's Zstandard decoder.
//!
//! The module deliberately owns only loader discovery, relocation parsing and slot
//! replacement. The decoded-buffer policy remains in the Rust core.
use core::ffi::{c_char, c_int, c_void};
use core::ptr;
use std::ffi::CStr;
use std::time::{Duration, Instant};
use std::sync::Mutex;
use core::sync::atomic::{AtomicBool, AtomicI32, AtomicUsize, Ordering};

type ZstdDecompress = unsafe extern "C" fn(
    context: *mut ZstdDctx,
    destination: *mut c_void,
    capacity: usize,
    source: *const c_void,
    compressed_size: usize,
) -> usize;

#[repr(C)]
struct ZstdDctx {
    _private: [u8; 0],
}

#[repr(C)]
struct DlPhdrInfo {
    address: usize,
    name: *const c_char,
    phdr: *const Elf64Phdr,
    phnum: u16,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct Elf64Phdr {
    kind: u32,
    flags: u32,
    offset: u64,
    vaddr: u64,
    paddr: u64,
    filesz: u64,
    memsz: u64,
    align: u64,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct Elf64Dyn {
    tag: i64,
    value: u64,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct Elf64Sym {
    name: u32,
    info: u8,
    other: u8,
    section: u16,
    value: u64,
    size: u64,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct Elf64Rela {
    offset: u64,
    info: u64,
    addend: i64,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct Elf64Rel {
    offset: u64,
    info: u64,
}

const PT_DYNAMIC: u32 = 2;
const DT_NULL: i64 = 0;
const DT_PLTRELSZ: i64 = 2;
const DT_STRTAB: i64 = 5;
const DT_SYMTAB: i64 = 6;
const DT_RELA: i64 = 7;
const DT_RELASZ: i64 = 8;
const DT_REL: i64 = 17;
const DT_RELSZ: i64 = 18;
const DT_PLTREL: i64 = 20;
const DT_JMPREL: i64 = 23;
const R_AARCH64_GLOB_DAT: u32 = 1025;
const R_AARCH64_JUMP_SLOT: u32 = 1026;
const PAGE_SIZE: c_int = 30; // _SC_PAGESIZE on Android/Linux.
const PROT_READ: c_int = 1;
const PROT_WRITE: c_int = 2;
const MAX_DYNAMIC_ENTRIES: usize = 4096;
const MAX_RELOCATION_BYTES: usize = 4 * 1024 * 1024;
const FALLBACK_TIMEOUT_MS: u64 = 60_270;

static ORIGINAL_DECOMPRESS: AtomicUsize = AtomicUsize::new(0);
static STARTED: AtomicBool = AtomicBool::new(false);
static PATCHED: AtomicBool = AtomicBool::new(false);
static LIBRARY_SEEN: AtomicBool = AtomicBool::new(false);
static IMPORTS_SEEN: AtomicUsize = AtomicUsize::new(0);
static SLOTS_PATCHED: AtomicUsize = AtomicUsize::new(0);
static LOGGING: AtomicBool = AtomicBool::new(false);
static INCOMPLETE_REPORTS: AtomicUsize = AtomicUsize::new(0);
static PROTECTION_FAILURES: AtomicUsize = AtomicUsize::new(0);
static DECODE_CALLS: AtomicUsize = AtomicUsize::new(0);
static CANDIDATE_CALLS: AtomicUsize = AtomicUsize::new(0);
static PATCHED_RESOURCES: AtomicUsize = AtomicUsize::new(0);
static LAST_CANDIDATE_LEN: AtomicUsize = AtomicUsize::new(0);
static LAST_PATCH_FLAGS: AtomicUsize = AtomicUsize::new(0);

unsafe extern "C" {
    fn dl_iterate_phdr(
        callback: unsafe extern "C" fn(*mut DlPhdrInfo, usize, *mut c_void) -> c_int,
        data: *mut c_void,
    ) -> c_int;
    fn sysconf(name: c_int) -> isize;
    fn mprotect(address: *mut c_void, length: usize, protection: c_int) -> c_int;
    fn eventfd(initial: u32, flags: c_int) -> c_int;
    fn poll(fds: *mut PollFd, count: usize, timeout_ms: c_int) -> c_int;
    fn read(fd: c_int, buffer: *mut c_void, count: usize) -> isize;
    fn write(fd: c_int, buffer: *const c_void, count: usize) -> isize;
    fn close(fd: c_int) -> c_int;
    fn __errno() -> *mut c_int;
    fn pthread_create(
        thread: *mut usize,
        attributes: *const c_void,
        start: unsafe extern "C" fn(*mut c_void) -> *mut c_void,
        argument: *mut c_void,
    ) -> c_int;
    fn pthread_detach(thread: usize) -> c_int;
    fn __android_log_print(priority: c_int, tag: *const c_char, format: *const c_char, ...) -> c_int;
    fn hqb_process_decoded_resource(data: *mut u8, len: usize) -> u32;
}

#[repr(C)]
struct PollFd { fd: c_int, events: i16, revents: i16 }
const POLLIN: i16 = 0x0001;
const EINTR: c_int = 4;
const EFD_CLOEXEC: c_int = 0x80000;
const EFD_NONBLOCK: c_int = 0x800;
static LOAD_EVENT_FD: AtomicI32 = AtomicI32::new(-1);
// Serialize the rare notifier write against descriptor shutdown to close eventfd safely.
static LOAD_EVENT_LOCK: Mutex<()> = Mutex::new(());

fn fallback_delay_ms(round: u32) -> c_int {
    match round {
        0 => 100, 1 => 200, 2 => 400, 3 => 800, 4 => 1_600,
        _ => 2_000,
    }
}

const LOG_TAG: &[u8] = b"HideQuestBloat/Pathway\0";
const LOG_STATUS_TAG: &[u8] = b"LSPosed-Bridge\0";

fn log_error(message: &'static [u8]) {
    unsafe {
        __android_log_print(6, LOG_TAG.as_ptr().cast(), message.as_ptr().cast());
    }
}

fn log_info(message: &'static [u8]) {
    if LOGGING.load(Ordering::Relaxed) {
        unsafe {
            __android_log_print(4, LOG_TAG.as_ptr().cast(), message.as_ptr().cast());
        }
    }
}

fn write_status(stage: &'static [u8]) {
    unsafe {
        __android_log_print(
            4,
            LOG_STATUS_TAG.as_ptr().cast(),
            b"HideQuestBloat/Pathway: NATIVE_STATUS stage=%s library_seen=%d imports_seen=%d slots_patched=%d decode_hook=%d protection_failures=%d decode_calls=%d candidate_calls=%d patched_resources=%d last_candidate_len=%d last_patch_flags=%d\0".as_ptr().cast(),
            stage.as_ptr().cast::<c_char>(),
            i32::from(LIBRARY_SEEN.load(Ordering::Relaxed)),
            IMPORTS_SEEN.load(Ordering::Relaxed) as i32,
            SLOTS_PATCHED.load(Ordering::Relaxed) as i32,
            i32::from(PATCHED.load(Ordering::Relaxed)),
            PROTECTION_FAILURES.load(Ordering::Relaxed) as i32,
            DECODE_CALLS.load(Ordering::Relaxed) as i32,
            CANDIDATE_CALLS.load(Ordering::Relaxed) as i32,
            PATCHED_RESOURCES.load(Ordering::Relaxed) as i32,
            LAST_CANDIDATE_LEN.load(Ordering::Relaxed) as i32,
            LAST_PATCH_FLAGS.load(Ordering::Relaxed) as i32,
        );
    }
}

unsafe extern "C" fn zstd_decompress_hook(
    context: *mut ZstdDctx,
    destination: *mut c_void,
    capacity: usize,
    source: *const c_void,
    compressed_size: usize,
) -> usize {
    let original = ORIGINAL_DECOMPRESS.load(Ordering::Acquire);
    if original == 0 {
        return usize::MAX;
    }
    let original: ZstdDecompress = unsafe { core::mem::transmute(original) };
    let decoded = unsafe { original(context, destination, capacity, source, compressed_size) };
    let calls = DECODE_CALLS.fetch_add(1, Ordering::Relaxed) + 1;
    if destination.is_null() || decoded == 0 || decoded > capacity {
        if calls == 1 {
            write_status(b"zstd_decode_seen\0");
        }
        return decoded;
    }

    // Fast reject avoids entering the policy core for unrelated resources.
    let first = unsafe { *(destination.cast::<u8>()) };
    let candidate = matches!(decoded, 48_192 | 48_800 | 34_032 | 27_208 | 24_377 | 21_583)
        || (decoded <= 65_536 && first == b'{');
    if !candidate {
        if calls == 1 {
            write_status(b"zstd_decode_seen\0");
        }
        return decoded;
    }

    LAST_CANDIDATE_LEN.store(decoded, Ordering::Relaxed);
    let candidates = CANDIDATE_CALLS.fetch_add(1, Ordering::Relaxed) + 1;
    let flags = unsafe { hqb_process_decoded_resource(destination.cast(), decoded) };
    LAST_PATCH_FLAGS.store(flags as usize, Ordering::Relaxed);
    // Report the first candidate and first successful edit only. Per-resource
    // counters remain available in memory; repetitive status log writes are avoided.
    let patched_count = if flags != 0 {
        PATCHED_RESOURCES.fetch_add(1, Ordering::Relaxed) + 1
    } else {
        PATCHED_RESOURCES.load(Ordering::Relaxed)
    };
    if candidates == 1 || (flags != 0 && patched_count == 1) {
        write_status(if flags != 0 {
            b"resource_patched\0"
        } else {
            b"candidate_unpatched\0"
        });
    }
    decoded
}

unsafe fn make_slot_writable(slot: *mut usize) -> bool {
    if slot.is_null() {
        return false;
    }
    let page_size = unsafe { sysconf(PAGE_SIZE) };
    if page_size <= 0 {
        PROTECTION_FAILURES.fetch_add(1, Ordering::Relaxed);
        return false;
    }
    let page_size = page_size as usize;
    let page = (slot as usize) & !(page_size - 1);
    if unsafe { mprotect(page as *mut c_void, page_size, PROT_READ | PROT_WRITE) } != 0 {
        PROTECTION_FAILURES.fetch_add(1, Ordering::Relaxed);
        return false;
    }
    let replacement = zstd_decompress_hook as usize;
    unsafe { slot.write(replacement) };
    // Match the existing RELRO restoration behavior.
    let restored = unsafe { mprotect(page as *mut c_void, page_size, PROT_READ) == 0 };
    if !restored {
        PROTECTION_FAILURES.fetch_add(1, Ordering::Relaxed);
    }
    restored
}

#[derive(Default)]
struct DynamicTables {
    symtab: *const Elf64Sym,
    strtab: *const u8,
    jmprel: *const u8,
    rela: *const Elf64Rela,
    rel: *const Elf64Rel,
    relasz: usize,
    relsz: usize,
    pltrelsz: usize,
    pltrel: i64,
}

unsafe fn read_dynamic_tables(
    base: usize,
    dynamic: *const Elf64Dyn,
    dynamic_entries: usize,
) -> Option<DynamicTables> {
    if dynamic.is_null() || dynamic_entries == 0 {
        return None;
    }
    let mut tables = DynamicTables { pltrel: DT_RELA, ..DynamicTables::default() };
    let mut terminated = false;
    for index in 0..dynamic_entries.min(MAX_DYNAMIC_ENTRIES) {
        let entry = unsafe { dynamic.add(index).read() };
        if entry.tag == DT_NULL {
            terminated = true;
            break;
        }
        let pointer = base.wrapping_add(entry.value as usize);
        match entry.tag {
            DT_SYMTAB => tables.symtab = pointer as *const Elf64Sym,
            DT_STRTAB => tables.strtab = pointer as *const u8,
            DT_JMPREL => tables.jmprel = pointer as *const u8,
            DT_RELA => tables.rela = pointer as *const Elf64Rela,
            DT_RELASZ => tables.relasz = entry.value as usize,
            DT_REL => tables.rel = pointer as *const Elf64Rel,
            DT_RELSZ => tables.relsz = entry.value as usize,
            DT_PLTRELSZ => tables.pltrelsz = entry.value as usize,
            DT_PLTREL => tables.pltrel = entry.value as i64,
            _ => {}
        }
    }
    (terminated && !tables.symtab.is_null() && !tables.strtab.is_null()).then_some(tables)
}

unsafe fn patch_one_relocation(
    base: usize,
    tables: &DynamicTables,
    offset: u64,
    info: u64,
    seen: &mut [usize; 8],
    seen_count: &mut usize,
    matched: &mut usize,
    patched: &mut usize,
) {
    let relocation_type = (info & 0xffff_ffff) as u32;
    if relocation_type != R_AARCH64_JUMP_SLOT && relocation_type != R_AARCH64_GLOB_DAT {
        return;
    }
    let symbol_index = (info >> 32) as usize;
    let symbol = unsafe { tables.symtab.add(symbol_index).read() };
    let name = unsafe { CStr::from_ptr(tables.strtab.add(symbol.name as usize).cast()) };
    if name.to_bytes() != b"ZSTD_decompressDCtx" {
        return;
    }

    let slot = base.wrapping_add(offset as usize);
    if seen[..*seen_count].contains(&slot) {
        return;
    }
    if *seen_count < seen.len() {
        seen[*seen_count] = slot;
        *seen_count += 1;
    }
    *matched += 1;

    let slot_ptr = slot as *mut usize;
    let current = unsafe { slot_ptr.read() };
    if current == 0 {
        return;
    }
    if current != zstd_decompress_hook as usize {
        ORIGINAL_DECOMPRESS.store(current, Ordering::Release);
        if !unsafe { make_slot_writable(slot_ptr) } {
            return;
        }
    }
    *patched += 1;
}

unsafe fn scan_relocations(base: usize, tables: &DynamicTables) -> (usize, usize) {
    let mut matched = 0;
    let mut patched = 0;
    let mut seen = [0usize; 8];
    let mut seen_count = 0;

    if !tables.rela.is_null() && tables.relasz > 0 && tables.relasz <= MAX_RELOCATION_BYTES {
        let count = tables.relasz / core::mem::size_of::<Elf64Rela>();
        for index in 0..count {
            let item = unsafe { tables.rela.add(index).read() };
            unsafe {
                patch_one_relocation(base, tables, item.offset, item.info,
                    &mut seen, &mut seen_count, &mut matched, &mut patched);
            }
        }
    }
    if !tables.rel.is_null() && tables.relsz > 0 && tables.relsz <= MAX_RELOCATION_BYTES {
        let count = tables.relsz / core::mem::size_of::<Elf64Rel>();
        for index in 0..count {
            let item = unsafe { tables.rel.add(index).read() };
            unsafe {
                patch_one_relocation(base, tables, item.offset, item.info,
                    &mut seen, &mut seen_count, &mut matched, &mut patched);
            }
        }
    }
    if !tables.jmprel.is_null() && tables.pltrelsz > 0 && tables.pltrelsz <= MAX_RELOCATION_BYTES {
        if tables.pltrel == DT_RELA {
            let entries = tables.jmprel.cast::<Elf64Rela>();
            let count = tables.pltrelsz / core::mem::size_of::<Elf64Rela>();
            for index in 0..count {
                let item = unsafe { entries.add(index).read() };
                unsafe {
                    patch_one_relocation(base, tables, item.offset, item.info,
                        &mut seen, &mut seen_count, &mut matched, &mut patched);
                }
            }
        } else if tables.pltrel == DT_REL {
            let entries = tables.jmprel.cast::<Elf64Rel>();
            let count = tables.pltrelsz / core::mem::size_of::<Elf64Rel>();
            for index in 0..count {
                let item = unsafe { entries.add(index).read() };
                unsafe {
                    patch_one_relocation(base, tables, item.offset, item.info,
                        &mut seen, &mut seen_count, &mut matched, &mut patched);
                }
            }
        }
    }
    (matched, patched)
}

unsafe extern "C" fn inspect_loaded_library(
    info: *mut DlPhdrInfo,
    _size: usize,
    _data: *mut c_void,
) -> c_int {
    if info.is_null() {
        return 0;
    }
    let info = unsafe { &*info };
    if info.name.is_null() || info.phdr.is_null() {
        return 0;
    }
    let name = unsafe { CStr::from_ptr(info.name) }.to_bytes();
    if !name.windows(b"libshell.so".len()).any(|part| part == b"libshell.so") {
        return 0;
    }
    LIBRARY_SEEN.store(true, Ordering::Relaxed);

    let mut dynamic = ptr::null();
    let mut dynamic_entries = 0usize;
    for index in 0..info.phnum as usize {
        let header = unsafe { info.phdr.add(index).read() };
        if header.kind == PT_DYNAMIC {
            dynamic = info.address.wrapping_add(header.vaddr as usize) as *const Elf64Dyn;
            dynamic_entries = (header.memsz as usize / core::mem::size_of::<Elf64Dyn>())
                .min(MAX_DYNAMIC_ENTRIES);
            break;
        }
    }
    if dynamic.is_null() || dynamic_entries == 0 {
        log_error(b"libshell PT_DYNAMIC segment is missing\0");
        write_status(b"dynamic_segment_missing\0");
        return 1;
    }
    let Some(tables) = (unsafe {
        read_dynamic_tables(info.address, dynamic, dynamic_entries)
    }) else {
        log_error(b"libshell PT_DYNAMIC tables could not be parsed\0");
        write_status(b"dynamic_tables_invalid\0");
        return 1;
    };
    let (matched, patched) = unsafe { scan_relocations(info.address, &tables) };
    IMPORTS_SEEN.store(matched, Ordering::Relaxed);
    SLOTS_PATCHED.store(patched, Ordering::Relaxed);
    if matched > 0 && matched == patched && ORIGINAL_DECOMPRESS.load(Ordering::Acquire) != 0 {
        PATCHED.store(true, Ordering::Release);
        write_status(b"hooks_installed\0");
        log_info(b"direct decoded-buffer hook installed\0");
    } else {
        let report = INCOMPLETE_REPORTS.fetch_add(1, Ordering::Relaxed) + 1;
        if report == 1 || report % 50 == 0 {
            log_error(b"libshell ZSTD hook incomplete\0");
            write_status(b"hook_incomplete\0");
        }
    }
    1
}

unsafe extern "C" fn watcher(_argument: *mut c_void) -> *mut c_void {
    write_status(b"watcher_started\0");
    let fd = LOAD_EVENT_FD.load(Ordering::Acquire);
    let mut fallback_round = 0u32;
    let fallback_started = Instant::now();
    let fallback_window = Duration::from_millis(FALLBACK_TIMEOUT_MS);

    // First scan is immediate for libraries loaded before LSPosed finished attaching.
    unsafe { dl_iterate_phdr(inspect_loaded_library, ptr::null_mut()) };

    while !PATCHED.load(Ordering::Acquire) && fallback_started.elapsed() < fallback_window {
        let remaining = fallback_window.saturating_sub(fallback_started.elapsed());
        let remaining_ms = remaining.as_millis().min(c_int::MAX as u128) as c_int;
        let timeout = fallback_delay_ms(fallback_round).min(remaining_ms.max(1));
        let mut descriptor = PollFd { fd, events: POLLIN, revents: 0 };
        let result = if fd >= 0 {
            unsafe { poll(&mut descriptor, 1, timeout) }
        } else {
            -1
        };

        if result > 0 && (descriptor.revents & POLLIN) != 0 {
            let mut value = 0u64;
            unsafe { read(fd, (&mut value as *mut u64).cast(), core::mem::size_of::<u64>()) };
            // Multiple concurrent library loads are coalesced by eventfd.
        } else {
            // Timeout/error fallback catches native dlopen paths not seen by Java hooks.
            fallback_round = fallback_round.saturating_add(1);
        }

        if !PATCHED.load(Ordering::Acquire) {
            unsafe { dl_iterate_phdr(inspect_loaded_library, ptr::null_mut()) };
        }
    }

    if !PATCHED.load(Ordering::Acquire) && fd >= 0 {
        // The compatibility scan is deliberately bounded. After it is exhausted, keep
        // a single worker blocked on eventfd rather than polling forever or discarding
        // late Java System.load/System.loadLibrary notifications.
        log_error(b"bounded loader fallback exhausted; waiting for load events\0");
        write_status(b"fallback_exhausted_event_wait\0");
        while !PATCHED.load(Ordering::Acquire) {
            let mut descriptor = PollFd { fd, events: POLLIN, revents: 0 };
            let result = unsafe { poll(&mut descriptor, 1, -1) };
            if result < 0 {
                // Signals may interrupt poll; retry without waking or spinning.
                if unsafe { *__errno() } == EINTR {
                    continue;
                }
                log_error(b"eventfd poll failed after loader fallback\0");
                write_status(b"event_wait_failed\0");
                break;
            }
            if (descriptor.revents & POLLIN) == 0 {
                log_error(b"eventfd became unavailable after loader fallback\0");
                write_status(b"event_wait_failed\0");
                break;
            }
            let mut value = 0u64;
            let bytes = unsafe {
                read(fd, (&mut value as *mut u64).cast(), core::mem::size_of::<u64>())
            };
            if bytes == core::mem::size_of::<u64>() as isize {
                unsafe { dl_iterate_phdr(inspect_loaded_library, ptr::null_mut()) };
            }
        }
    }

    if fd >= 0 {
        let _guard = LOAD_EVENT_LOCK.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        if LOAD_EVENT_FD.compare_exchange(fd, -1, Ordering::AcqRel, Ordering::Acquire).is_ok() {
            unsafe { close(fd); }
        }
    }
    ptr::null_mut()
}

pub fn notify_library_load() {
    let _guard = LOAD_EVENT_LOCK.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    let fd = LOAD_EVENT_FD.load(Ordering::Acquire);
    if fd < 0 { return; }
    let value = 1u64;
    unsafe {
        // Nonblocking eventfd: EAGAIN means an earlier notification is already pending.
        write(fd, (&value as *const u64).cast(), core::mem::size_of::<u64>());
    }
}

pub fn set_logging(enabled: bool) {
    LOGGING.store(enabled, Ordering::Relaxed);
}

pub fn start() -> bool {
    if STARTED.swap(true, Ordering::AcqRel) {
        return true;
    }
    let fd = unsafe { eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK) };
    if fd < 0 {
        STARTED.store(false, Ordering::Release);
        log_error(b"eventfd failed; direct decode watcher not started\0");
        return false;
    }
    LOAD_EVENT_FD.store(fd, Ordering::Release);

    let mut thread = 0usize;
    let result = unsafe { pthread_create(&mut thread, ptr::null(), watcher, ptr::null_mut()) };
    if result != 0 {
        let _guard = LOAD_EVENT_LOCK.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        if LOAD_EVENT_FD.compare_exchange(fd, -1, Ordering::AcqRel, Ordering::Acquire).is_ok() {
            unsafe { close(fd) };
        }
        STARTED.store(false, Ordering::Release);
        log_error(b"pthread_create failed for direct decode watcher\0");
        return false;
    }
    unsafe { pthread_detach(thread) };
    log_info(b"event-driven ZSTD loader notifications with bounded fallback started\0");
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fallback_schedule_uses_slow_adaptive_backoff() {
        assert_eq!(fallback_delay_ms(0), 100);
        assert_eq!(fallback_delay_ms(1), 200);
        assert_eq!(fallback_delay_ms(2), 400);
        assert_eq!(fallback_delay_ms(3), 800);
        assert_eq!(fallback_delay_ms(4), 1_600);
        assert_eq!(fallback_delay_ms(5), 2_000);
        assert_eq!(fallback_delay_ms(59), 2_000);
    }

    #[test]
    fn fallback_scan_window_remains_bounded() {
        let initial_backoff: u64 = (0..6)
            .map(|round| fallback_delay_ms(round) as u64)
            .sum();
        assert_eq!(initial_backoff, 5_100);
        assert_eq!(FALLBACK_TIMEOUT_MS, 60_270);
        assert!(FALLBACK_TIMEOUT_MS > initial_backoff);
    }

    #[test]
    fn recognizes_only_aarch64_plt_and_global_data_relocations() {
        assert_eq!(R_AARCH64_JUMP_SLOT, 1026);
        assert_eq!(R_AARCH64_GLOB_DAT, 1025);
        assert_ne!(R_AARCH64_JUMP_SLOT, 0);
        assert_ne!(R_AARCH64_GLOB_DAT, 0);
    }

    #[test]
    fn dynamic_table_layout_matches_elf64_abi() {
        assert_eq!(core::mem::size_of::<Elf64Dyn>(), 16);
        assert_eq!(core::mem::size_of::<Elf64Sym>(), 24);
        assert_eq!(core::mem::size_of::<Elf64Rela>(), 24);
        assert_eq!(core::mem::size_of::<Elf64Rel>(), 16);
    }

    #[test]
    fn dynamic_table_reader_honors_pt_dynamic_extent_and_terminator() {
        let backing = [0u64; 4];
        let base = backing.as_ptr() as usize;
        let entries = [
            Elf64Dyn { tag: DT_SYMTAB, value: 0 },
            Elf64Dyn { tag: DT_STRTAB, value: 8 },
            Elf64Dyn { tag: DT_NULL, value: 0 },
        ];
        let complete = unsafe { read_dynamic_tables(base, entries.as_ptr(), entries.len()) };
        assert!(complete.is_some());

        let truncated = unsafe { read_dynamic_tables(base, entries.as_ptr(), entries.len() - 1) };
        assert!(truncated.is_none());
    }

    #[test]
    fn relocation_info_splits_symbol_and_type() {
        let symbol = 0x1234_5678u64;
        let kind = R_AARCH64_JUMP_SLOT as u64;
        let info = (symbol << 32) | kind;
        assert_eq!((info >> 32) as usize, symbol as usize);
        assert_eq!((info & 0xffff_ffff) as u32, R_AARCH64_JUMP_SLOT);
    }
}
