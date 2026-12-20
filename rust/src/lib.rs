//! DEMI-GOD Desk Buddy (`desk_buddy_rs`) — Crisp 128x128 Dual-Layer Pixel Art Engine in Rust -> WASM
//!
//! Zero external crate dependencies. Compiles to a tiny ~15 KB `wasm32-unknown-unknown` binary.
//!
//! Layer 1 (`bg_buf`): Cozy dark AMOLED studio wall, 4-pane live weather window, wall shelf,
//!                     warm lamp ambient wall glow, and celebration confetti.
//! Layer 2 (HTML/CSS): Crisp giant Depth Clock + real Watch 4 notification cards sitting
//!                     physically BEHIND the character's hair & shoulders.
//! Layer 3 (`fg_buf`): Razor-sharp outlined pixel dev guy, over-ear headphones, hoodie with
//!                     live monitor + lamp rim lighting, ergonomic chair, wooden desk, glowing
//!                     monitor, RGB keyboard, DEMI-GOD mini PC tower, coffee mug, & desk lamp.

use core::cell::UnsafeCell;

const W: usize = 128;
const H: usize = 128;
const BUF_LEN: usize = W * H * 4;

const MAX_DROPS: usize = 20;
const MAX_CONFETTI: usize = 32;
const MAX_NOTES: usize = 12;

#[derive(Copy, Clone)]
struct Drop {
    x: f32,
    y: f32,
    spd: f32,
}

#[derive(Copy, Clone)]
struct Confetti {
    active: bool,
    x: f32,
    y: f32,
    vx: f32,
    vy: f32,
    col: u32,
    life: i32,
}

#[derive(Copy, Clone)]
struct Note {
    active: bool,
    x: f32,
    y: f32,
    col: u32,
    life: i32,
}

struct Buffers {
    bg_buf: [u8; BUF_LEN],
    fg_buf: [u8; BUF_LEN],
    timer_buf: [u8; BUF_LEN],
}

struct Engine {
    rng: u32,
    init_done: bool,
    drops: [Drop; MAX_DROPS],
    confetti: [Confetti; MAX_CONFETTI],
    notes: [Note; MAX_NOTES],
}

impl Engine {
    const fn new() -> Self {
        Self {
            rng: 0x9E37_79B9,
            init_done: false,
            drops: [Drop { x: 0.0, y: 0.0, spd: 1.0 }; MAX_DROPS],
            confetti: [Confetti {
                active: false,
                x: 0.0,
                y: 0.0,
                vx: 0.0,
                vy: 0.0,
                col: 0,
                life: 0,
            }; MAX_CONFETTI],
            notes: [Note {
                active: false,
                x: 0.0,
                y: 0.0,
                col: 0,
                life: 0,
            }; MAX_NOTES],
        }
    }

    #[inline]
    fn next_rand(&mut self) -> u32 {
        let mut x = self.rng;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        self.rng = x;
        x
    }

    #[inline]
    fn rand_f32(&mut self) -> f32 {
        (self.next_rand() & 0xFFFF) as f32 / 65535.0
    }

    fn ensure_init(&mut self) {
        if self.init_done {
            return;
        }
        self.init_done = true;
        for i in 0..MAX_DROPS {
            self.drops[i] = Drop {
                x: 13.0 + ((i as f32 * 5.9) % 28.0),
                y: 33.0 + ((i as f32 * 4.1) % 26.0),
                spd: 0.85 + (i % 3) as f32 * 0.4,
            };
        }
    }

    fn spawn_confetti(&mut self, count: u32) {
        self.ensure_init();
        let palette: [u32; 5] = [0x38BDF8FF, 0xFF5A1FFF, 0x7CE8D8FF, 0xFACC15FF, 0xFFFFFFFF];
        let mut spawned = 0;
        for i in 0..MAX_CONFETTI {
            if !self.confetti[i].active && spawned < count {
                let rx = 24.0 + self.rand_f32() * 80.0;
                let ry = 14.0 + self.rand_f32() * 18.0;
                let vx = (self.rand_f32() - 0.5) * 1.1;
                let vy = 0.55 + self.rand_f32() * 0.85;
                let col = palette[(self.next_rand() as usize) % palette.len()];
                let life = 55 + (self.next_rand() % 35) as i32;
                self.confetti[i] = Confetti {
                    active: true,
                    x: rx,
                    y: ry,
                    vx,
                    vy,
                    col,
                    life,
                };
                spawned += 1;
            }
        }
    }

    // ── LAYER 1: COZY DARK AMOLED ROOM + LIVE 4-PANE WEATHER WINDOW + WALL SHELF ──
    fn draw_bg(&mut self, bg: &mut [u8; BUF_LEN], tick: u32, mood: u32, sky: u32, lamp_on: bool) {
        let is_sleep = mood == 6;
        let is_cinema = mood == 5;

        let wall = if is_sleep {
            0x04060BFF
        } else if is_cinema {
            0x05060CFF
        } else {
            0x090D16FF
        };
        clear_buf(bg, wall);

        rect(bg, 0, 92, 128, 36, 0x040509FF);
        rect(bg, 0, 88, 128, 1, 0x111726FF);

        // Warm ambient desk-lamp glow cone on right wall
        if lamp_on && !is_sleep && !is_cinema {
            radial_glow(bg, 102, 72, 42, 255, 178, 82, 74);
            radial_glow(bg, 98, 76, 22, 255, 210, 125, 48);
        }

        // Cool subtle monitor bounce on left wall
        if !is_sleep {
            let (mr, mg, mb) = match mood {
                4 => (255, 59, 48),   // hot GPU red
                3 => (192, 132, 252), // music purple
                5 => (245, 158, 11),  // cinema amber
                2 => (255, 115, 45),  // blender render orange
                _ => (56, 189, 248),  // crisp dev cyan
            };
            radial_glow(bg, 38, 74, 28, mr, mg, mb, 36);
        }

        // 1. CRISP 4-PANE LIVE WEATHER WINDOW (Left wall: x=13..41, y=32..59)
        let wx = 13;
        let wy = 32;
        let ww = 28;
        let wh = 27;
        rect(bg, wx - 2, wy - 2, ww + 4, wh + 4, 0x06080EFF);
        rect(bg, wx - 1, wy - 1, ww + 2, wh + 2, 0x263147FF);

        match sky {
            0 => {
                rect(bg, wx, wy, ww, 15, 0x38BDF8FF);
                rect(bg, wx, wy + 15, ww, wh - 15, 0x7DD3FCFF);
                let c1 = wx + ((tick / 14) % 20) as i32;
                rect(bg, c1, wy + 4, 9, 3, 0xF8FAFCFF);
                rect(bg, c1 + 2, wy + 3, 5, 1, 0xFFFFFFFF);
                let c2 = wx + (((tick / 20) + 12) % 21) as i32;
                rect(bg, c2, wy + 11, 7, 2, 0xE0F2FEFF);
                rect(bg, wx + 1, wy + 19, 5, 8, 0x1E3A5FFF);
                rect(bg, wx + 8, wy + 17, 6, 10, 0x254A78FF);
                rect(bg, wx + 16, wy + 20, 5, 7, 0x1E3A5FFF);
                rect(bg, wx + 22, wy + 18, 5, 9, 0x172D4AFF);
            }
            1 => {
                rect(bg, wx, wy, ww, 8, 0x5B21B6FF);
                rect(bg, wx, wy + 8, ww, 7, 0xDB2777FF);
                rect(bg, wx, wy + 15, ww, wh - 15, 0xF97316FF);
                rect(bg, wx + 16, wy + 13, 6, 6, 0xFDE047FF);
                rect(bg, wx + 17, wy + 12, 4, 1, 0xFEF08AFF);
                rect(bg, wx, wy + 20, 7, 7, 0x1E1B4BFF);
                rect(bg, wx + 9, wy + 18, 6, 9, 0x1E1B4BFF);
                rect(bg, wx + 17, wy + 21, 11, 6, 0x1E1B4BFF);
            }
            3 => {
                rect(bg, wx, wy, ww, wh, 0x0B182DFF);
                rect(bg, wx, wy + 19, ww, 8, 0x071020FF);
                rect(bg, wx + 2, wy + 18, 5, 9, 0x0F213CFF);
                rect(bg, wx + 10, wy + 16, 6, 11, 0x112747FF);
                rect(bg, wx + 19, wy + 19, 7, 8, 0x0E1E36FF);
                put_px(bg, wx + 12, wy + 19, 0xFBBF24FF);
                put_px(bg, wx + 21, wy + 22, 0x38BDF8FF);
                for i in 0..MAX_DROPS {
                    self.drops[i].y += self.drops[i].spd;
                    self.drops[i].x -= self.drops[i].spd * 0.28;
                    if self.drops[i].y > (wy + wh - 2) as f32 {
                        self.drops[i].y = (wy + 1) as f32;
                        self.drops[i].x = (wx + 2) as f32 + self.rand_f32() * (ww - 4) as f32;
                    }
                    if self.drops[i].x < (wx + 1) as f32 {
                        self.drops[i].x = (wx + ww - 2) as f32;
                    }
                    rect(bg, self.drops[i].x as i32, self.drops[i].y as i32, 1, 2, 0x60A5FAFF);
                }
            }
            _ => {
                rect(bg, wx, wy, ww, wh, 0x070E1EFF);
                rect(bg, wx + 5, wy + 4, 5, 5, 0xFDE68AFF);
                rect(bg, wx + 7, wy + 4, 4, 4, 0x070E1EFF);
                let tw = ((tick / 16) % 2) == 0;
                put_px(bg, wx + 17, wy + 4, if tw { 0xFFFFFFFF } else { 0x64748BFF });
                put_px(bg, wx + 23, wy + 8, if !tw { 0xFEF08AFF } else { 0x475569FF });
                put_px(bg, wx + 13, wy + 10, 0x94A3B8FF);
                put_px(bg, wx + 4, wy + 13, if !tw { 0xE2E8F0FF } else { 0x475569FF });
                rect(bg, wx + 1, wy + 19, 6, 8, 0x0F1C33FF);
                rect(bg, wx + 9, wy + 16, 7, 11, 0x132440FF);
                rect(bg, wx + 18, wy + 18, 8, 9, 0x0E1A2EFF);
                put_px(bg, wx + 3, wy + 21, 0xFBBF24FF);
                put_px(bg, wx + 11, wy + 18, 0xFBBF24FF);
                put_px(bg, wx + 13, wy + 22, 0x38BDF8FF);
                put_px(bg, wx + 20, wy + 20, 0xFBBF24FF);
                put_px(bg, wx + 23, wy + 23, 0xF43F5EFF);
            }
        }
        rect(bg, wx + 13, wy, 2, wh, 0x263147FF);
        rect(bg, wx, wy + 13, ww, 2, 0x263147FF);
        rect(bg, wx - 3, wy + wh, ww + 6, 3, 0x3A4863FF);
        rect(bg, wx - 3, wy + wh, ww + 6, 1, 0x526587FF);

        // 2. FLOATING WOODEN WALL SHELF ON RIGHT
        let sx = 90;
        let sy = 46;
        rect(bg, sx - 1, sy - 1, 26, 5, 0x06080EFF);
        rect(bg, sx, sy, 24, 2, 0x966038FF);
        rect(bg, sx, sy + 2, 24, 1, 0x59361DFF);
        outlined_rect(bg, sx + 2, sy - 8, 3, 8, 0xE2E8F0FF, 0x090C12FF);
        outlined_rect(bg, sx + 6, sy - 7, 3, 7, 0xFF5A1FFF, 0x090C12FF);
        outlined_rect(bg, sx + 13, sy - 5, 7, 5, 0xC85A32FF, 0x090C12FF);
        rect(bg, sx + 12, sy - 6, 9, 2, 0xE07043FF);
        rect(bg, sx + 14, sy - 11, 5, 5, 0x16A34AFF);
        rect(bg, sx + 12, sy - 10, 3, 3, 0x4ADE80FF);
        rect(bg, sx + 18, sy - 10, 3, 3, 0x22C55EFF);
        put_px(bg, sx + 16, sy - 12, 0x86EFACFF);

        // 3. CELEBRATION CONFETTI
        for i in 0..MAX_CONFETTI {
            if !self.confetti[i].active {
                continue;
            }
            self.confetti[i].x += self.confetti[i].vx;
            self.confetti[i].y += self.confetti[i].vy;
            self.confetti[i].life -= 1;
            rect(
                bg,
                self.confetti[i].x as i32,
                self.confetti[i].y as i32,
                2,
                2,
                self.confetti[i].col,
            );
            if self.confetti[i].life <= 0 || self.confetti[i].y > 118.0 {
                self.confetti[i].active = false;
            }
        }
    }

    // ── LAYER 3: RAZOR-SHARP OUTLINED PIXEL DEV GUY + DESK + MONITOR + RIG + LAMP (ALPHA!) ──
    fn draw_fg(&mut self, fg: &mut [u8; BUF_LEN], tick: u32, mood: u32, flags: u32, strokes: u32) {
        clear_buf(fg, 0);

        let lamp_on = (flags & 1) != 0;
        let is_typing = (flags & 2) != 0 || mood == 1;
        let is_sipping = (flags & 4) != 0 || (flags & 128) != 0;
        let is_startled = (flags & 8) != 0;
        let is_annoyed = (flags & 16) != 0 || mood == 10;
        let is_happy = (flags & 32) != 0 || mood == 9;
        let notif_up = (flags & 256) != 0;
        let agent_waiting = (flags & 512) != 0;

        let is_music = mood == 3;
        let is_hot = mood == 4;
        let is_cinema = mood == 5;
        let is_sleep = mood == 6;
        let is_goal = mood == 7;
        let is_gaming = mood == 8;
        let is_render = mood == 2;

        let out = 0x080A10FF;
        let breath: i32 = if (tick % 32) > 16 { 1 } else { 0 };
        let beat: i32 = if is_music { ((tick / 5) % 2) as i32 } else { 0 };
        let goal_hop: i32 = if is_goal { -(((tick / 4) % 2) as i32) * 4 } else { 0 };
        let blink = !is_sleep && !is_goal && (tick % 96) > 91;

        let (screen_col, rim_hoodie, rim_skin, hp_led) = if is_sleep {
            (0x0F172AFF, 0x25334DFF, 0xE5B58FFF, 0x334155FF)
        } else if is_hot {
            (0xFF3B30FF, 0x6E2733FF, 0xFFA594FF, 0xFF3B30FF)
        } else if is_music {
            (0xC084FCFF, 0x4A356EFF, 0xF3D6FFFF, 0xC084FCFF)
        } else if is_render {
            (0xFF6B2BFF, 0x5C3A2DFF, 0xFFD9BEFF, 0xFF5A1FFF)
        } else if is_gaming {
            (0xF43F5EFF, 0x5E283CFF, 0xFFCDD6FF, 0xF43F5EFF)
        } else if is_cinema {
            (0xF59E0BFF, 0x4A3B22FF, 0xFDE6BAFF, 0xF59E0BFF)
        } else {
            let sc = if is_typing && (tick % 4 < 2) { 0x7DD3FCFF } else { 0x38BDF8FF };
            (sc, 0x3A5D8CFF, 0xFFE6CEFF, 0x38BDF8FF)
        };

        // 1. ERGONOMIC GAMING CHAIR BACKREST
        let ch_y = 66 + goal_hop;
        outlined_rect(fg, 60, ch_y, 26, 26, 0x1D2436FF, out);
        rect(fg, 62, ch_y - 2, 22, 3, 0x2B354FFF);
        rect(fg, 62, ch_y - 3, 22, 1, out);
        rect(fg, 63, ch_y + 3, 20, 19, 0x141926FF);
        rect(fg, 64, ch_y + 5, 2, 14, hp_led);
        rect(fg, 80, ch_y + 5, 2, 14, hp_led);

        // 2. OUR PIXEL DEV GUY
        let cx: i32 = 60;
        let cy: i32 = (if is_sleep { 68 } else { 50 })
            + (if is_typing { 0 } else { breath })
            + beat
            + goal_hop;

        if is_sleep {
            outlined_rect(fg, cx - 2, 74, 28, 17, 0x24324BFF, out);
            rect(fg, cx + 1, 73, 22, 4, 0x324566FF);
            outlined_rect(fg, cx - 10, 84, 22, 7, 0x384D70FF, out);
            outlined_rect(fg, cx - 5, 70, 20, 15, 0xF2C19BFF, out);
            outlined_rect(fg, cx - 6, 67, 22, 7, 0x191522FF, out);
            rect(fg, cx + 9, 71, 7, 11, 0x191522FF);
            rect(fg, cx - 1, 79, 5, 1, 0x3B2418FF);
            let z = ((tick % 44) / 3) as i32;
            rect(fg, cx + 17, 62 - z, 4, 1, 0x7AA2FFFF);
            put_px(fg, cx + 19, 63 - z, 0x7AA2FFFF);
            put_px(fg, cx + 18, 64 - z, 0x7AA2FFFF);
            rect(fg, cx + 17, 65 - z, 4, 1, 0x7AA2FFFF);
        } else {
            // Cozy Tech Hoodie Torso
            outlined_rect(fg, cx + 1, cy + 21, 24, 21, 0x263550FF, out);
            rect(fg, cx + 1, cy + 21, 5, 20, rim_hoodie);
            rect(fg, cx + 21, cy + 22, 4, 19, if lamp_on { 0x3F3640FF } else { 0x1A2336FF });
            outlined_rect(fg, cx + 4, cy + 19, 18, 5, 0x35496EFF, out);
            rect(fg, cx + 8, cy + 24, 1, 7, hp_led);
            rect(fg, cx + 12, cy + 24, 1, 6, hp_led);

            // Neck & Sculpted Head
            rect(fg, cx + 9, cy + 17, 7, 4, 0xD2956EFF);
            outlined_rect(fg, cx + 3, cy + 2, 19, 16, 0xF5C7A2FF, out);
            rect(fg, cx + 3, cy + 5, 3, 12, rim_skin);
            rect(fg, cx + 18, cy + 5, 4, 12, 0xDDA37DFF);
            put_px(fg, cx + 9, cy + 12, 0xD2956EFF);
            outlined_rect(fg, cx + 21, cy + 9, 3, 5, 0xE6B08AFF, out);

            // Super Clear Expressive Eyes
            let look_up = is_startled || notif_up || agent_waiting;
            let eye_y = cy + if look_up { 7 } else { 9 };
            let lx = cx + 5;
            let rx = cx + 13;

            if blink {
                rect(fg, lx, eye_y + 2, 4, 1, 0x16121CFF);
                rect(fg, rx, eye_y + 2, 4, 1, 0x16121CFF);
            } else if is_goal || is_happy {
                rect(fg, lx + 1, eye_y, 2, 1, 0x16121CFF);
                put_px(fg, lx, eye_y + 1, 0x16121CFF);
                put_px(fg, lx + 3, eye_y + 1, 0x16121CFF);
                rect(fg, rx + 1, eye_y, 2, 1, 0x16121CFF);
                put_px(fg, rx, eye_y + 1, 0x16121CFF);
                put_px(fg, rx + 3, eye_y + 1, 0x16121CFF);
            } else if is_music {
                rect(fg, lx, eye_y + 1, 4, 1, 0x16121CFF);
                put_px(fg, lx + 1, eye_y + 2, 0x16121CFF);
                put_px(fg, lx + 2, eye_y + 2, 0x16121CFF);
                rect(fg, rx, eye_y + 1, 4, 1, 0x16121CFF);
                put_px(fg, rx + 1, eye_y + 2, 0x16121CFF);
                put_px(fg, rx + 2, eye_y + 2, 0x16121CFF);
            } else if (flags & 64) != 0 {
                rect(fg, lx, eye_y + 1, 4, 2, 0x15111BFF);
                put_px(fg, lx, eye_y + 1, 0xFFFFFFFF);
                rect(fg, rx, eye_y + 1, 4, 2, 0x15111BFF);
                put_px(fg, rx, eye_y + 1, 0xFFFFFFFF);
                rect(fg, lx, eye_y - 1, 4, 1, 0x1E1826FF);
                rect(fg, rx, eye_y - 1, 4, 1, 0x1E1826FF);
            } else {
                let idle_gaze: i32 = match (tick / 42) % 4 {
                    1 => -1,
                    3 => 1,
                    _ => 0,
                };
                let gx: i32 = if look_up { 0 } else if is_typing { -1 } else { idle_gaze };
                let gy: i32 = if look_up { -1 } else { 0 };
                rect(fg, lx, eye_y, 4, 4, 0xFFFDFBFF);
                rect(fg, rx, eye_y, 4, 4, 0xFFFDFBFF);
                rect(fg, lx + 1 + gx, eye_y + 1 + gy, 2, 3, 0x14111AFF);
                rect(fg, rx + 1 + gx, eye_y + 1 + gy, 2, 3, 0x14111AFF);
                put_px(fg, lx + 1 + gx, eye_y + 1 + gy, 0xFFFFFFFF);
                put_px(fg, rx + 1 + gx, eye_y + 1 + gy, 0xFFFFFFFF);

                if is_annoyed || is_hot {
                    rect(fg, lx, eye_y - 2, 3, 1, 0x1A1522FF);
                    put_px(fg, lx + 3, eye_y - 1, 0x1A1522FF);
                    rect(fg, rx + 1, eye_y - 2, 3, 1, 0x1A1522FF);
                    put_px(fg, rx, eye_y - 1, 0x1A1522FF);
                } else {
                    rect(fg, lx, eye_y - 2, 4, 1, 0x261F30FF);
                    rect(fg, rx, eye_y - 2, 4, 1, 0x261F30FF);
                }
            }

            if is_hot {
                rect(fg, lx - 1, cy + 14, 3, 1, 0xFB7185FF);
                rect(fg, rx + 2, cy + 14, 3, 1, 0xFB7185FF);
                let sd = (tick % 8) as i32;
                rect(fg, cx + 18, cy + 6 + sd, 2, 3, 0x38BDF8FF);
                put_px(fg, cx + 18, cy + 6 + sd, 0xE0F2FEFF);
            } else if is_happy || is_goal {
                rect(fg, lx - 1, cy + 13, 2, 1, 0xF9A8A8FF);
                rect(fg, rx + 3, cy + 13, 2, 1, 0xF9A8A8FF);
            }

            // Mouth
            if is_goal {
                rect(fg, cx + 8, cy + 14, 5, 3, 0xA83244FF);
                rect(fg, cx + 9, cy + 14, 3, 1, 0xFFFFFFFF);
            } else if is_startled {
                rect(fg, cx + 9, cy + 14, 3, 2, 0x8C4238FF);
            } else if is_annoyed {
                rect(fg, cx + 8, cy + 15, 5, 1, 0x7A382EFF);
            } else if is_happy || is_music {
                rect(fg, cx + 8, cy + 14, 5, 1, 0x8F4B3EFF);
                put_px(fg, cx + 9, cy + 15, 0x8F4B3EFF);
                put_px(fg, cx + 11, cy + 15, 0x8F4B3EFF);
            } else {
                rect(fg, cx + 9, cy + 15, 4, 1, 0x995645FF);
            }

            // Stylish Layered Messy Hair
            outlined_rect(fg, cx + 1, cy - 2, 22, 6, 0x1A1624FF, out);
            outlined_rect(fg, cx + 4, cy - 5, 16, 4, 0x1A1624FF, out);
            rect(fg, cx + 6, cy - 6, 9, 2, 0x2A243BFF);
            rect(fg, cx + 6, cy - 7, 9, 1, out);
            rect(fg, cx + 1, cy + 3, 4, 5, 0x1A1624FF);
            rect(fg, cx + 2, cy + 3, 1, 4, 0x354B6EFF);
            rect(fg, cx + 8, cy + 2, 5, 3, 0x1A1624FF);
            rect(fg, cx + 18, cy + 2, 6, 12, 0x1A1624FF);
            rect(fg, cx + 24, cy + 3, 1, 10, out);
            rect(fg, cx + 20, cy + 4, 2, 6, 0x2D2740FF);

            // Sleek Over-Ear Studio Headphones
            rect(fg, cx + 4, cy - 7, 16, 2, 0x334155FF);
            rect(fg, cx + 4, cy - 8, 16, 1, out);
            rect(fg, cx + 7, cy - 7, 10, 1, hp_led);
            outlined_rect(fg, cx + 19, cy + 7, 5, 8, 0x1E293BFF, out);
            rect(fg, cx + 20, cy + 8, 3, 6, 0x334155FF);
            rect(fg, cx + 21, cy + 9, 2, 4, hp_led);

            // Arms & Hands
            if is_goal {
                outlined_rect(fg, cx - 3, cy + 12, 5, 12, rim_hoodie, out);
                outlined_rect(fg, cx - 3, cy + 9, 4, 4, 0xF5C7A2FF, out);
                outlined_rect(fg, cx + 24, cy + 12, 5, 12, 0x263550FF, out);
                outlined_rect(fg, cx + 25, cy + 9, 4, 4, 0xF5C7A2FF, out);
            } else if is_sipping {
                outlined_rect(fg, cx + 12, cy + 22, 8, 7, 0x35496EFF, out);
                outlined_rect(fg, cx + 6, cy + 17, 6, 6, 0xFF5A1FFF, out);
                rect(fg, cx + 12, cy + 18, 2, 4, 0xFF5A1FFF);
                rect(fg, cx + 7, cy + 17, 4, 1, 0xF4F3EEFF);
                let st = (tick % 4) as i32;
                rect(fg, cx + 8, cy + 14 - st, 1, 2, 0xF4F3EEBB);
            } else if is_typing {
                let tap_l: i32 = ((strokes + (tick / 2)) % 2) as i32 * 2;
                let tap_r: i32 = ((strokes + (tick / 2) + 1) % 2) as i32 * 2;
                outlined_rect(fg, cx - 6, cy + 28, 12, 6, rim_hoodie, out);
                outlined_rect(fg, cx - 10, cy + 32 - tap_l, 5, 4, 0xF5C7A2FF, out);
                outlined_rect(fg, cx + 4, cy + 29, 13, 6, 0x2D4163FF, out);
                outlined_rect(fg, cx + 1, cy + 33 - tap_r, 5, 4, 0xF5C7A2FF, out);
            } else {
                // Relaxed resting arms at desk when not typing
                outlined_rect(fg, cx - 2, cy + 29, 8, 8, rim_hoodie, out);
                outlined_rect(fg, cx - 3, cy + 36, 5, 3, 0xF5C7A2FF, out);
                outlined_rect(fg, cx + 14, cy + 29, 9, 8, 0x2D4163FF, out);
                outlined_rect(fg, cx + 14, cy + 36, 5, 3, 0xF5C7A2FF, out);
            }
        }

        // 3. WARM WOODEN STUDIO DESK
        let dy: i32 = 92;
        rect(fg, 4, dy - 1, 120, 1, out);
        rect(fg, 4, dy, 120, 5, 0x7A4E32FF);
        rect(fg, 4, dy, 120, 1, 0xA66E49FF);
        rect(fg, 4, dy + 5, 120, 3, 0x4A2E1CFF);
        rect(fg, 4, dy + 8, 120, 1, out);
        rect(fg, 4, dy + 9, 120, 27, 0x05060AFF);
        rect(fg, 20, dy + 9, 5, 27, 0x261810FF);
        rect(fg, 103, dy + 9, 5, 27, 0x261810FF);

        // Desk Mat
        rect(fg, 34, dy + 1, 54, 4, 0x131824FF);
        rect(fg, 35, dy + 1, 52, 1, 0x222C42FF);

        // 4. DEMI-GOD MINI PC TOWER
        outlined_rect(fg, 11, dy - 21, 12, 21, 0x141926FF, out);
        rect(fg, 12, dy - 20, 10, 19, 0x1F273BFF);
        rect(fg, 14, dy - 17, 6, 13, 0x090D16FF);
        let pc_col = if is_sleep {
            0x1E3A5FFF
        } else if is_hot {
            if (tick % 6) < 3 { 0xFF1744FF } else { 0xFF9F0AFF }
        } else {
            0x00E5FFFF
        };
        rect(fg, 15, dy - 15, 4, 2, pc_col);
        rect(fg, 15, dy - 11, 4, 2, pc_col);
        rect(fg, 15, dy - 7, 3, 1, 0x4ADE80FF);
        if is_hot {
            let sy = (tick % 14) as i32;
            rect(fg, 13 + (sy % 2), dy - 23 - sy, 3, 3, 0xF87171BB);
            rect(fg, 18 - (sy % 2), dy - 26 - ((sy + 7) % 14), 2, 2, 0xFBBF24AA);
        }

        // 5. ANGLED GLOWING DEV MONITOR
        outlined_rect(fg, 32, dy - 3, 10, 3, 0x243047FF, out);
        outlined_rect(fg, 35, dy - 8, 4, 5, 0x334155FF, out);
        outlined_rect(fg, 27, dy - 26, 17, 19, 0x1E2638FF, out);
        rect(fg, 29, dy - 24, 14, 15, 0x0B1120FF);
        rect(fg, 41, dy - 24, 3, 15, screen_col);
        if !is_sleep {
            let scroll = ((tick / 4) % 4) as i32;
            if is_music {
                for b in 0..4 {
                    let bh = 3 + ((tick as i32 * 3 + b * 5) % 9).abs();
                    rect(fg, 30 + b * 3, dy - 11 - bh, 2, bh, 0xC084FCFF);
                }
            } else {
                rect(fg, 30, dy - 22 + scroll, 7, 1, screen_col);
                rect(fg, 30, dy - 19 + scroll, 9, 1, 0x7CE8D8FF);
                rect(fg, 30, dy - 16 + scroll, 6, 1, 0xFF5A1FFF);
                rect(fg, 30, dy - 13, 8, 1, 0x94A3B8FF);
            }
            let sr = ((screen_col >> 24) & 0xFF) as u8;
            let sg = ((screen_col >> 16) & 0xFF) as u8;
            let sb = ((screen_col >> 8) & 0xFF) as u8;
            radial_glow(fg, 44, dy - 15, 16, sr, sg, sb, 65);
        }

        // 6. RGB MECHANICAL KEYBOARD
        outlined_rect(fg, 47, dy - 3, 22, 4, 0x1E293BFF, out);
        rect(fg, 48, dy - 2, 20, 1, if is_typing { 0x7CE8D8FF } else if is_hot { 0xFF3B30FF } else { 0x475569FF });
        let mut kx = 48;
        while kx < 67 {
            put_px(fg, kx, dy - 3, 0xCBD5E1FF);
            kx += 2;
        }
        if is_typing && (tick % 2 == 0) {
            let sx = 49 + (((strokes * 5 + tick) % 16) as i32);
            rect(fg, sx, dy - 6, 2, 1, 0x7CE8D8FF);
        }

        // 7. STEAMING ORANGE COFFEE MUG (or Popcorn in Cinema Mode!)
        if is_cinema {
            outlined_rect(fg, 85, dy - 9, 9, 9, 0xEF4444FF, out);
            rect(fg, 87, dy - 9, 2, 9, 0xFFFFFFFF);
            rect(fg, 91, dy - 9, 2, 9, 0xFFFFFFFF);
            outlined_rect(fg, 84, dy - 12, 11, 3, 0xFDE047FF, out);
        } else if !is_sipping {
            outlined_rect(fg, 85, dy - 7, 7, 7, 0xFF5A1FFF, out);
            rect(fg, 92, dy - 6, 2, 4, 0xFF5A1FFF);
            rect(fg, 86, dy - 7, 5, 1, 0xF4F3EEFF);
            if !is_sleep {
                let st = ((tick / 5) % 4) as i32;
                rect(fg, 87 + (st % 2), dy - 10 - st, 1, 2, 0xF4F3EE99);
                rect(fg, 90 - (st % 2), dy - 12 - ((st + 2) % 4), 1, 2, 0xF4F3EE66);
            }
        }

        // 8. CRISP ARTICULATED ARCHITECT DESK LAMP (cleanly outlined base, elbow arm, & flared dome shade!)
        // Weighted stepped base
        outlined_rect(fg, 103, dy - 3, 11, 3, 0x2D3748FF, out);
        rect(fg, 105, dy - 4, 7, 1, 0x4A5568FF);
        // Clean continuous articulated lower arm (angled slightly right to elbow)
        outlined_rect(fg, 108, dy - 13, 2, 9, 0x94A3B8FF, out);
        // Silver elbow joint pivot
        outlined_rect(fg, 108, dy - 15, 3, 3, 0xE2E8F0FF, out);
        // Clean continuous upper arm angling up-left into lamp shade cap
        outlined_rect(fg, 106, dy - 20, 2, 6, 0xCBD5E1FF, out);
        outlined_rect(fg, 104, dy - 23, 3, 4, 0xCBD5E1FF, out);
        // Classic flared burnt-orange dome lamp shade
        outlined_rect(fg, 100, dy - 25, 6, 2, 0xD94814FF, out); // narrow top cap
        outlined_rect(fg, 98, dy - 23, 10, 3, 0xFF5A1FFF, out); // mid dome
        outlined_rect(fg, 96, dy - 20, 14, 3, 0xFF5A1FFF, out); // flared lower rim
        rect(fg, 99, dy - 22, 6, 1, 0xFF9466FF);                // crisp specular highlight
        rect(fg, 97, dy - 18, 12, 1, 0xCC4110FF);               // underside lip shadow
        // Warm glowing bulb recessed neatly inside flared hood
        rect(fg, 99, dy - 17, 8, 2, if lamp_on && !is_sleep { 0xFDE68AFF } else { 0x1E293BFF });
        if lamp_on && !is_sleep {
            radial_glow(fg, 103, dy - 13, 17, 255, 210, 120, 62);
        }

        // 9. PULSING AGENT-WAITING ORB ABOVE MONITOR (Claude / Antigravity waiting for input!)
        if agent_waiting && !is_sleep {
            let pulse_on = ((tick / 6) % 2) == 0;
            let orb_y = dy - 31 - if pulse_on { 1 } else { 0 };
            let orb_col = if pulse_on { 0xFF7CE8D8u32.rotate_left(8) } else { 0xE07A5FFF };
            // Clean crisp coral/mint alert badge with '!' above monitor
            let badge_col = if pulse_on { 0x7CE8D8FF } else { 0xE07A5FFF };
            let _ = orb_col;
            outlined_rect(fg, 32, orb_y, 7, 7, badge_col, out);
            rect(fg, 35, orb_y + 1, 1, 3, 0x090D16FF);
            put_px(fg, 35, orb_y + 5, 0x090D16FF);
            if pulse_on {
                radial_glow(fg, 35, orb_y + 3, 10, 124, 232, 216, 70);
            }
        }

        // 10. FLOATING MUSIC NOTES
        if is_music {
            if tick % 12 == 0 {
                let nx = 68.0 + self.rand_f32() * 18.0;
                for i in 0..MAX_NOTES {
                    if !self.notes[i].active {
                        self.notes[i] = Note {
                            active: true,
                            x: nx,
                            y: 44.0,
                            col: if (tick % 24) == 0 { 0xC084FCFF } else { 0x7CE8D8FF },
                            life: 34,
                        };
                        break;
                    }
                }
            }
            for i in 0..MAX_NOTES {
                if !self.notes[i].active {
                    continue;
                }
                self.notes[i].y -= 0.55;
                self.notes[i].x += if ((tick + i as u32) % 8) < 4 { 0.25 } else { -0.25 };
                self.notes[i].life -= 1;
                let nx = self.notes[i].x as i32;
                let ny = self.notes[i].y as i32;
                let col = self.notes[i].col;
                rect(fg, nx, ny, 2, 2, col);
                rect(fg, nx + 1, ny - 4, 1, 4, col);
                rect(fg, nx + 2, ny - 4, 3, 1, col);
                if self.notes[i].life <= 0 {
                    self.notes[i].active = false;
                }
            }
        }
    }

    // ── VIEW 1: FOCUS & COFFEE BREAK TIMER SCENE ──
    fn draw_timer(&mut self, tb: &mut [u8; BUF_LEN], tick: u32, timer_mode: u32) {
        clear_buf(tb, 0x090C14FF);
        let out = 0x06080DFF;

        rect(tb, 20, 48, 88, 3, 0x8F5A34FF);
        rect(tb, 20, 48, 88, 1, 0xB87A4BFF);

        let bob: i32 = ((tick / 8) % 2) as i32;
        let mx = 34;
        let my = 24 + bob;
        outlined_rect(tb, mx - 1, my + 16, 18, 8, 0x263550FF, out);
        outlined_rect(tb, mx + 1, my + 4, 14, 12, 0xF5C7A2FF, out);
        outlined_rect(tb, mx, my, 16, 5, 0x1A1624FF, out);
        rect(tb, mx + 3, my - 2, 10, 2, 0x334155FF);
        rect(tb, mx + 5, my - 2, 6, 1, if timer_mode == 1 { 0xFF5A1FFF } else { 0x7CE8D8FF });
        if timer_mode == 1 {
            rect(tb, mx + 4, my + 9, 2, 1, 0x15111BFF);
            rect(tb, mx + 10, my + 9, 2, 1, 0x15111BFF);
        } else {
            rect(tb, mx + 4, my + 9, 3, 2, 0x15111BFF);
            put_px(tb, mx + 4, my + 9, 0xFFFFFFFF);
            rect(tb, mx + 10, my + 9, 3, 2, 0x15111BFF);
            put_px(tb, mx + 10, my + 9, 0xFFFFFFFF);
        }

        if timer_mode == 1 {
            outlined_rect(tb, 66, 32, 16, 16, 0x8F4F24FF, out);
            rect(tb, 67, 33, 14, 14, 0xB36834FF);
            rect(tb, 69, 37, 10, 6, 0xF4F3EEFF);
            rect(tb, 71, 39, 6, 1, 0x3B2418FF);
            outlined_rect(tb, 68, 27, 12, 5, 0xD4AF37FF, out);
            rect(tb, 73, 22, 2, 5, 0xCBD5E1FF);
            let crank = if ((tick / 5) % 2) == 0 { 2 } else { -5 };
            outlined_rect(tb, 73 + crank, 21, 6, 2, 0xFACC15FF, out);
            outlined_rect(tb, 87, 40, 7, 8, 0xFF5A1FFF, out);
            rect(tb, 94, 42, 2, 4, 0xFF5A1FFF);
            rect(tb, 88, 40, 5, 1, 0xF4F3EEFF);
            let st = (tick % 4) as i32;
            rect(tb, 89, 36 - st, 1, 3, 0xF4F3EEAA);
        } else {
            outlined_rect(tb, 66, 27, 24, 17, 0x1E293BFF, out);
            rect(tb, 68, 29, 20, 13, 0x090D16FF);
            let pulse = ((tick / 4) % 8) as i32;
            rect(tb, 70, 31, 8 + (pulse % 5), 1, 0x7CE8D8FF);
            rect(tb, 70, 34, 12, 1, 0xFF5A1FFF);
            rect(tb, 70, 37, 7 + ((pulse + 3) % 6), 1, 0x38BDF8FF);
            rect(tb, 70, 40, 10, 1, 0xF4F3EEFF);
            rect(tb, 75, 44, 6, 4, 0x475569FF);
        }
    }
}

/// Zero-initialized framebuffers live purely in WASM `.bss` (0 bytes on disk!)
struct WasmCell<T>(UnsafeCell<T>);
unsafe impl<T> Sync for WasmCell<T> {}

static BUFS: WasmCell<Buffers> = WasmCell(UnsafeCell::new(Buffers {
    bg_buf: [0; BUF_LEN],
    fg_buf: [0; BUF_LEN],
    timer_buf: [0; BUF_LEN],
}));
static ENGINE: WasmCell<Engine> = WasmCell(UnsafeCell::new(Engine::new()));

#[inline]
fn bufs_mut() -> &'static mut Buffers {
    unsafe { &mut *BUFS.0.get() }
}

#[inline]
fn engine_mut() -> &'static mut Engine {
    unsafe { &mut *ENGINE.0.get() }
}

// ── PIXEL RASTERIZER HELPERS ──
#[inline]
fn clear_buf(buf: &mut [u8; BUF_LEN], rgba: u32) {
    if rgba == 0 {
        buf.fill(0);
        return;
    }
    let r = ((rgba >> 24) & 0xFF) as u8;
    let g = ((rgba >> 16) & 0xFF) as u8;
    let b = ((rgba >> 8) & 0xFF) as u8;
    let a = (rgba & 0xFF) as u8;
    let mut i = 0;
    while i < BUF_LEN {
        buf[i] = r;
        buf[i + 1] = g;
        buf[i + 2] = b;
        buf[i + 3] = a;
        i += 4;
    }
}

#[inline]
fn put_px(buf: &mut [u8; BUF_LEN], x: i32, y: i32, rgba: u32) {
    if x < 0 || y < 0 || x >= W as i32 || y >= H as i32 {
        return;
    }
    let idx = ((y as usize) * W + (x as usize)) * 4;
    let sr = ((rgba >> 24) & 0xFF) as u32;
    let sg = ((rgba >> 16) & 0xFF) as u32;
    let sb = ((rgba >> 8) & 0xFF) as u32;
    let sa = (rgba & 0xFF) as u32;
    if sa == 255 {
        buf[idx] = sr as u8;
        buf[idx + 1] = sg as u8;
        buf[idx + 2] = sb as u8;
        buf[idx + 3] = 255;
    } else if sa > 0 {
        let da = buf[idx + 3] as u32;
        if da == 0 {
            buf[idx] = sr as u8;
            buf[idx + 1] = sg as u8;
            buf[idx + 2] = sb as u8;
            buf[idx + 3] = sa as u8;
        } else {
            let inv = 255 - sa;
            buf[idx] = ((sr * sa + buf[idx] as u32 * inv) / 255) as u8;
            buf[idx + 1] = ((sg * sa + buf[idx + 1] as u32 * inv) / 255) as u8;
            buf[idx + 2] = ((sb * sa + buf[idx + 2] as u32 * inv) / 255) as u8;
            let out_a = sa + (da * inv) / 255;
            buf[idx + 3] = if out_a > 255 { 255 } else { out_a as u8 };
        }
    }
}

#[inline]
fn rect(buf: &mut [u8; BUF_LEN], x: i32, y: i32, w: i32, h: i32, rgba: u32) {
    if w <= 0 || h <= 0 {
        return;
    }
    let x0 = x.max(0);
    let y0 = y.max(0);
    let x1 = (x + w).min(W as i32);
    let y1 = (y + h).min(H as i32);
    for yy in y0..y1 {
        for xx in x0..x1 {
            put_px(buf, xx, yy, rgba);
        }
    }
}

#[inline]
fn outlined_rect(buf: &mut [u8; BUF_LEN], x: i32, y: i32, w: i32, h: i32, fill: u32, outline: u32) {
    rect(buf, x - 1, y, w + 2, h, outline);
    rect(buf, x, y - 1, w, h + 2, outline);
    rect(buf, x, y, w, h, fill);
}

fn radial_glow(buf: &mut [u8; BUF_LEN], cx: i32, cy: i32, rad: i32, r: u8, g: u8, b: u8, max_a: u8) {
    let r2 = (rad * rad) as f32;
    let x0 = (cx - rad).max(0);
    let y0 = (cy - rad).max(0);
    let x1 = (cx + rad).min(W as i32 - 1);
    let y1 = (cy + rad).min(H as i32 - 1);
    for y in y0..=y1 {
        let dy = (y - cy) as f32;
        for x in x0..=x1 {
            let dx = (x - cx) as f32;
            let d2 = dx * dx + dy * dy;
            if d2 < r2 {
                let falloff = 1.0 - (d2 / r2);
                let a = (falloff * falloff * max_a as f32) as u32;
                if a > 2 {
                    let rgba = ((r as u32) << 24) | ((g as u32) << 16) | ((b as u32) << 8) | a;
                    put_px(buf, x, y, rgba);
                }
            }
        }
    }
}

// ── WASM FFI EXPORTS ──
#[no_mangle]
pub extern "C" fn width() -> u32 {
    W as u32
}

#[no_mangle]
pub extern "C" fn height() -> u32 {
    H as u32
}

#[no_mangle]
pub extern "C" fn bg_ptr() -> *const u8 {
    bufs_mut().bg_buf.as_ptr()
}

#[no_mangle]
pub extern "C" fn fg_ptr() -> *const u8 {
    bufs_mut().fg_buf.as_ptr()
}

#[no_mangle]
pub extern "C" fn timer_ptr() -> *const u8 {
    bufs_mut().timer_buf.as_ptr()
}

#[no_mangle]
pub extern "C" fn spawn_confetti(count: u32) {
    engine_mut().spawn_confetti(count);
}

#[no_mangle]
pub extern "C" fn render_frame(
    tick: u32,
    mood: u32,
    sky: u32,
    flags: u32,
    strokes: u32,
    timer_mode: u32,
    view: u32,
) {
    let eng = engine_mut();
    let bufs = bufs_mut();
    eng.ensure_init();
    if view == 0 {
        eng.draw_bg(&mut bufs.bg_buf, tick, mood, sky, (flags & 1) != 0);
        eng.draw_fg(&mut bufs.fg_buf, tick, mood, flags, strokes);
    } else {
        eng.draw_timer(&mut bufs.timer_buf, tick, timer_mode);
    }
}

// ── NATIVE ANDROID WEAR OS JNI BRIDGE (Zero external crates, direct AndroidBitmap_lockPixels!) ──
#[cfg(target_os = "android")]
mod android_jni {
    use super::*;
    use core::ffi::c_void;

    #[link(name = "jnigraphics")]
    extern "C" {
        fn AndroidBitmap_lockPixels(
            env: *mut c_void,
            jbitmap: *mut c_void,
            addr_ptr: *mut *mut c_void,
        ) -> i32;
        fn AndroidBitmap_unlockPixels(env: *mut c_void, jbitmap: *mut c_void) -> i32;
    }

    #[inline]
    unsafe fn blit_to_bitmap(env: *mut c_void, jbitmap: *mut c_void, src: &[u8; BUF_LEN]) {
        if jbitmap.is_null() {
            return;
        }
        let mut pixels: *mut c_void = core::ptr::null_mut();
        if AndroidBitmap_lockPixels(env, jbitmap, &mut pixels) != 0 || pixels.is_null() {
            return;
        }
        let dst = core::slice::from_raw_parts_mut(pixels as *mut u8, BUF_LEN);
        let mut i = 0;
        while i < BUF_LEN {
            let a = src[i + 3] as u32;
            if a == 255 {
                dst[i] = src[i];
                dst[i + 1] = src[i + 1];
                dst[i + 2] = src[i + 2];
                dst[i + 3] = 255;
            } else if a == 0 {
                dst[i] = 0;
                dst[i + 1] = 0;
                dst[i + 2] = 0;
                dst[i + 3] = 0;
            } else {
                dst[i] = ((src[i] as u32 * a) / 255) as u8;
                dst[i + 1] = ((src[i + 1] as u32 * a) / 255) as u8;
                dst[i + 2] = ((src[i + 2] as u32 * a) / 255) as u8;
                dst[i + 3] = a as u8;
            }
            i += 4;
        }
        AndroidBitmap_unlockPixels(env, jbitmap);
    }

    #[no_mangle]
    pub unsafe extern "C" fn Java_com_demigod_watchbuddy_BuddyEngine_nativeSpawnConfetti(
        _env: *mut c_void,
        _cls: *mut c_void,
        count: i32,
    ) {
        if count > 0 {
            engine_mut().spawn_confetti(count as u32);
        }
    }

    #[no_mangle]
    pub unsafe extern "C" fn Java_com_demigod_watchbuddy_BuddyEngine_nativeRenderFrame(
        env: *mut c_void,
        _cls: *mut c_void,
        tick: i32,
        mood: i32,
        sky: i32,
        flags: i32,
        strokes: i32,
        timer_mode: i32,
        view: i32,
        bg_bitmap: *mut c_void,
        fg_bitmap: *mut c_void,
        timer_bitmap: *mut c_void,
    ) {
        let eng = engine_mut();
        let bufs = bufs_mut();
        eng.ensure_init();
        if view == 0 {
            eng.draw_bg(&mut bufs.bg_buf, tick as u32, mood as u32, sky as u32, (flags & 1) != 0);
            eng.draw_fg(&mut bufs.fg_buf, tick as u32, mood as u32, flags as u32, strokes as u32);
            blit_to_bitmap(env, bg_bitmap, &bufs.bg_buf);
            blit_to_bitmap(env, fg_bitmap, &bufs.fg_buf);
        } else {
            eng.draw_timer(&mut bufs.timer_buf, tick as u32, timer_mode as u32);
            blit_to_bitmap(env, timer_bitmap, &bufs.timer_buf);
        }
    }
}
