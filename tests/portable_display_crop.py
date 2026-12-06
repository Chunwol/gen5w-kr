"""Execute the production crop wrapper with the stock five-argument ABI."""
import ctypes as C
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]

class CropAbiTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix="gen5w-crop-")
        source = (ROOT / "tools/portable/dalvik/display/display_native.c").read_text(encoding="utf-8")
        begin = source.index("static THUMB int crop(")
        end = source.index("static THUMB int render_local(", begin)
        harness = r'''#include "display_native.h"
#define THUMB
static struct { DPFrameLabel render; int in_render,crop_ok; } frame;
typedef __typeof__(frame) Local;
static int dynamic;
static uintptr_t forward;
static int dynamic_mode(void) {return dynamic;}
static Local *local(void) {return &frame;}
static uintptr_t original(int kind) {(void)kind;return forward;}
''' + source[begin:end] + r'''
uintptr_t wrapper(void) {return (uintptr_t)crop;}
void configure(uintptr_t target,int mode,int rendering,int x,int y,int w,int h) {
    forward=target;dynamic=mode;frame.in_render=rendering;frame.crop_ok=1;
    frame.render.geometry=(DPGeometry){1920,720,x,y,w,h};
}
int crop_ok(void) {return frame.crop_ok;}
'''
        path = Path(cls.temp.name)
        (path / "crop.c").write_text(harness, encoding="utf-8")
        binary = path / ("crop.dll" if os.name == "nt" else "crop.so")
        subprocess.run([shutil.which("gcc") or "cc", "-std=gnu99", "-shared", "-fPIC", "-O2", "-Wall", "-Wextra", "-Werror", "-I", str(ROOT / "tools/portable/dalvik/display"), str(path / "crop.c"), "-o", str(binary)], check=True)
        cls.lib = C.CDLL(str(binary))
        cls.lib.wrapper.restype = C.c_void_p
        cls.lib.configure.argtypes = [C.c_void_p] + [C.c_int] * 6
        cls.call_type = C.CFUNCTYPE(C.c_int, C.c_void_p, C.c_int, C.c_int, C.c_int, C.c_int)
        cls.crop = cls.call_type(cls.lib.wrapper())
    @classmethod
    def tearDownClass(cls):
        if os.name == "nt":
            import _ctypes
            _ctypes.FreeLibrary(cls.lib._handle)
        cls.temp.cleanup()
    def check_crop(self, mode, rendering, rect, geometry, expected, rc=0):
        calls = []
        @self.call_type
        def stock(renderer, left, top, right, bottom):
            calls.append((renderer, left, top, right, bottom))
            return rc
        self.lib.configure(C.cast(stock,C.c_void_p),mode,rendering,*geometry)
        self.assertEqual(self.crop(0x1234,*rect),rc)
        self.assertEqual(calls,[(0x1234,*expected)])
        self.assertEqual(self.lib.crop_ok(),0 if rendering and mode and rc else 1)
    def test_baseline_preserves_every_coordinate(self):
        for mode in (0,1):
            for rect in ((0,0,1279,719),(0,0,1919,719),(7,11,1278,718),(-2,9,300,699)):
                with self.subTest(mode=mode,rect=rect):
                    self.check_crop(mode,0,rect,(0,0,1280,720),rect)
    def test_dynamic_crop_passes_four_inclusive_coordinates(self):
        self.check_crop(1,1,(0,0,1919,719),(7,11,1000,600),(7,11,1006,610))
    def test_original_failure_is_preserved_and_prevents_ack(self):
        self.check_crop(1,1,(0,0,1919,719),(0,0,1280,720),(0,0,1279,719),-19)

if __name__ == "__main__":
    unittest.main()
