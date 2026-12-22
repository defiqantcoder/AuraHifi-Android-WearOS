//! Lock-free single-producer single-consumer (SPSC) ring buffer for real-time audio PCM bytes.

use std::cell::UnsafeCell;
use std::fmt;
use std::sync::atomic::{AtomicUsize, Ordering};

pub struct LockFreeRingBuffer {
    buf: Vec<UnsafeCell<u8>>,
    mask: usize,
    read_pos: AtomicUsize,
    write_pos: AtomicUsize,
}

impl fmt::Debug for LockFreeRingBuffer {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("LockFreeRingBuffer")
            .field("capacity", &self.capacity())
            .field("available_read", &self.available_read())
            .finish()
    }
}

// SAFETY: Single-producer (decode/JNI writer) and single-consumer (USB isochronous feeder)
// synchronize strictly through acquire/release atomic cursors.
unsafe impl Sync for LockFreeRingBuffer {}
unsafe impl Send for LockFreeRingBuffer {}

impl LockFreeRingBuffer {
    pub fn with_power_of_two_capacity(capacity: usize) -> Self {
        let cap = capacity.next_power_of_two().max(1024);
        let mut buf = Vec::with_capacity(cap);
        for _ in 0..cap {
            buf.push(UnsafeCell::new(0));
        }
        Self {
            buf,
            mask: cap - 1,
            read_pos: AtomicUsize::new(0),
            write_pos: AtomicUsize::new(0),
        }
    }

    pub fn capacity(&self) -> usize {
        self.buf.len()
    }

    pub fn available_read(&self) -> usize {
        let w = self.write_pos.load(Ordering::Acquire);
        let r = self.read_pos.load(Ordering::Relaxed);
        w.wrapping_sub(r)
    }

    pub fn available_write(&self) -> usize {
        self.capacity().saturating_sub(self.available_read())
    }

    pub fn write(&self, data: &[u8]) -> usize {
        let writable = self.available_write().min(data.len());
        let w = self.write_pos.load(Ordering::Relaxed);
        for (i, &byte) in data.iter().take(writable).enumerate() {
            let slot = (w.wrapping_add(i)) & self.mask;
            // SAFETY: slot is exclusively owned by producer until write_pos advances.
            unsafe {
                *self.buf[slot].get() = byte;
            }
        }
        self.write_pos
            .store(w.wrapping_add(writable), Ordering::Release);
        writable
    }

    pub fn read(&self, out: &mut [u8]) -> usize {
        let readable = self.available_read().min(out.len());
        let r = self.read_pos.load(Ordering::Relaxed);
        for (i, dst) in out.iter_mut().take(readable).enumerate() {
            let slot = (r.wrapping_add(i)) & self.mask;
            // SAFETY: slot is exclusively owned by consumer until read_pos advances.
            *dst = unsafe { *self.buf[slot].get() };
        }
        self.read_pos
            .store(r.wrapping_add(readable), Ordering::Release);
        readable
    }
}
