"""Check real DictationLid JNI prototypes and execute the bridge under -Xcheck:jni.

The language model is stubbed, so these tests cover ABI and buffer safety only.
"""
import os
import re
import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
JNI = ROOT / 'TMessagesProj/jni'
JAVA = ROOT / 'TMessagesProj/src/main/java/org/telegram/ui/Dictation/DictationLid.java'


def test_dictation_lid_jni_contract_and_buffers(tmp_path):
    javac = shutil.which('javac')
    java = shutil.which('java')
    gcc = shutil.which('gcc')
    if not all((javac, java, gcc)):
        pytest.skip('JDK and GCC are required for the JNI integration fixture')
    home = Path(os.environ.get('JAVA_HOME', r'C:/Program Files/Java/jdk-21'))
    if not (home / 'include/jni.h').exists():
        home = Path(javac).resolve().parents[1]
    declarations = '\n'.join(re.findall(r'private static native [^;]+;', JAVA.read_text('utf-8')))
    assert len(declarations.splitlines()) == 8
    source = tmp_path / 'DictationLid.java'
    source.write_text('''package org.telegram.ui.Dictation;
import java.util.Arrays;
public class DictationLid {
DECLARATIONS
static void check(boolean b) { if (!b) throw new AssertionError(); }
public static void main(String[] args) {
    System.load(args[0]);
    check(nativeLoad(null)==0); check(nativeLoad(new byte[0])==0);
    check(nativeLoad(new byte[]{0})==0);
    nativeFree(0); check(nativeLanguages(0)==null);
    long model=nativeLoad(new byte[]{1}); check(model!=0);
    check(Arrays.equals(nativeLanguages(model),new String[]{"en","ru"}));
    byte[] pcm={12,34,0,64,0,(byte)128};
    float[] out=new float[2];
    check(!nativePredict(0,pcm,0,6,false,false,out));
    check(!nativePredict(model,null,0,0,false,false,out));
    check(!nativePredict(model,pcm,0,6,false,false,null));
    check(!nativePredict(model,pcm,0,6,false,false,new float[1]));
    int[][] bad={{-2,2},{0,-2},{1,2},{0,3},{2,6},{2147483646,4}};
    for(int[] region:bad) {
        check(!nativePredict(model,pcm,region[0],region[1],false,false,out));
        check(nativeSpeech(model,pcm,region[0],region[1],false)==null);
    }
    for(boolean exact:new boolean[]{false,true}) for(boolean fast:new boolean[]{false,true}) {
        check(nativePredict(model,pcm,2,4,exact,fast,out));
        check(out[0]==(exact?1.5f:0.5f));
        check(out[1]==(fast?9f:7f));
    }
    check(!nativeRestrict(0,out,"ru"));
    check(!nativeRestrict(model,null,"ru"));
    check(!nativeRestrict(model,out,null));
    check(!nativeRestrict(model,new float[1],"ru"));
    check(nativeRestrict(model,out,"ru")); check(out[0]==0 && out[1]==1);
    check(!nativeSetVad(0,new byte[]{1}));
    check(!nativeSetVad(model,null)); check(!nativeSetVad(model,new byte[0]));
    check(nativeSpeech(model,pcm,2,4,false)==null);
    check(nativeSpeechMs(model,new float[32],0,32,false)==-1);
    check(nativeSetVad(model,new byte[]{1}));
    for(boolean fast:new boolean[]{false,true}) {
        check(Arrays.equals(nativeSpeech(model,pcm,2,4,fast),new byte[]{0,64,0,(byte)128}));
        check(nativeSpeechMs(model,new float[48],16,32,fast)==2);
    }
    check(nativeSpeech(model,null,0,0,false)==null);
    check(nativeSpeech(0,pcm,0,6,false)==null);
    check(nativeSpeechMs(model,null,0,0,false)==-1);
    check(nativeSpeechMs(0,new float[2],0,2,false)==-1);
    check(nativeSpeechMs(model,new float[2],1,2,false)==-1);
    check(nativeSpeechMs(model,new float[2],-1,1,false)==-1);
    check(nativeSpeechMs(model,new float[2],2147483647,1,false)==-1);
    nativeFree(model);
    // A second copy exercises the beside-core model and its VAD lifecycle.
    model=nativeLoad(new byte[]{2}); check(model!=0);
    check(nativePredict(model,pcm,2,4,false,false,out)); check(out[1]==9);
    check(nativeSetVad(model,new byte[]{1}));
    check(nativeSpeechMs(model,new float[16],0,16,false)==1);
    nativeFree(model);
    System.out.println("JNI contract and boundary checks passed");
}
}
'''.replace('DECLARATIONS', declarations), encoding='utf-8')
    subprocess.run([javac, '-h', str(tmp_path), '-d', str(tmp_path), str(source)], check=True, capture_output=True)
    header = tmp_path / 'org_telegram_ui_Dictation_DictationLid.h'
    # Supply only the Android affinity interface. The actual JNI implementation is compiled unchanged.
    (tmp_path / 'sched.h').write_text('''#include <stddef.h>
typedef struct { int unused; } cpu_set_t;
static inline int sched_setaffinity(int p,size_t n,const cpu_set_t *s) { return 0; }
''')
    stub = tmp_path / 'model_stub.c'
    stub.write_text('''#include "tinylid.h"
#include <stdlib.h>
#include <string.h>
#include "sched.h"
struct TinylidModel { int vad; };
static int beside;
int dictation_threads(void) { return 2; }
int dictation_beside_threads(void) { return beside; }
int dictation_pin_fast(cpu_set_t *s) { return 1; }
int dictation_pin_beside(cpu_set_t *s) { return 1; }
TinylidModel *tinylid_load(const uint8_t *p,size_t n) {
 if(!n || !p[0]) return NULL;
 beside=p[0]==2?2:0;
 return calloc(1,sizeof(TinylidModel));
}
void tinylid_free(TinylidModel *m) { free(m); }
uint32_t tinylid_num_languages(const TinylidModel *m) { return 2; }
const char *tinylid_language(const TinylidModel *m,uint32_t i) { return i?"ru":"en"; }
void tinylid_set_threads(TinylidModel *m,uint32_t n) {}
int32_t tinylid_predict(const TinylidModel *m,const float *a,size_t n,uint32_t rate,int32_t exact,float *p) {
 if(n!=2 || rate!=16000 || a[0]!=0.5f || a[1]!=-1.0f) return -1;
 p[0]=a[0]+exact; p[1]=7; return 0;
}
int32_t tinylid_predict_parallel(const TinylidModel *m,const float *a,size_t n,uint32_t rate,int32_t exact,float *p) {
 int32_t r=tinylid_predict(m,a,n,rate,exact,p); p[1]=9; return r;
}
int32_t tinylid_restrict(const TinylidModel *m,const float *p,const char *s,float *o) { o[0]=0; o[1]=1; return 0; }
int32_t tinylid_set_vad(TinylidModel *m,const uint8_t *p,size_t n) { m->vad=1; return 0; }
int64_t tinylid_speech(const TinylidModel *m,const float *a,size_t n,float *o) {
 if(!m->vad) return -1;
 memcpy(o,a,n*sizeof(float)); return n;
}
''')
    library = tmp_path / ('lid_fixture.dll' if os.name == 'nt' else 'liblid_fixture.so')
    command = [gcc, '-shared', '-Wall', '-Wextra', '-Werror=incompatible-pointer-types',
               '-I', str(tmp_path), '-I', str(home / 'include'),
               '-I', str(home / ('include/win32' if os.name == 'nt' else 'include/linux')),
               '-I', str(JNI / 'tinyasr/include'), '-include', str(header),
               str(JNI / 'tinylid_jni.c'), str(stub), '-o', str(library)]
    if os.name != 'nt':
        command.insert(1, '-fPIC')
    compiled = subprocess.run(command, capture_output=True, text=True)
    assert compiled.returncode == 0, compiled.stdout + compiled.stderr
    result = subprocess.run([java, '-Xcheck:jni', '-cp', str(tmp_path),
                             'org.telegram.ui.Dictation.DictationLid', str(library)],
                            capture_output=True, text=True)
    assert result.returncode == 0, result.stdout + result.stderr
    assert 'JNI contract and boundary checks passed' in result.stdout
    assert 'WARNING' not in result.stdout + result.stderr
