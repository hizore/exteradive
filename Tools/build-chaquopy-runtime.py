"""Build the two patched Chaquopy bridge libraries from the pinned submodule."""

from argparse import ArgumentParser
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import os
import re
import shutil
import subprocess
import sys


def main():
    parser = ArgumentParser(description=__doc__)
    for name in ('source', 'target', 'ndk', 'cmake', 'out'):
        parser.add_argument(f'--{name}', required=True, type=Path)
    parser.add_argument('--abi', required=True, choices=('arm64-v8a', 'armeabi-v7a'))
    args = parser.parse_args()
    if sys.version_info[:2] != (3, 11):
        parser.error('set CHAQUOPY_BUILD_PYTHON to a Python 3.11 executable')
    try:
        import Cython
        if Cython.__version__ != '3.0.11':
            raise ImportError()
    except ImportError:
        parser.error('install Cython==3.0.11 for CHAQUOPY_BUILD_PYTHON')

    ninja = args.cmake.with_name('ninja.exe' if os.name == 'nt' else 'ninja')
    out = args.out.resolve()
    out.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix=f'build-{args.abi}-', dir=out.parent) as temp:
        work = Path(temp)
        prefix = work / 'target'
        with ZipFile(args.target) as archive:
            archive.extractall(prefix, (name for name in archive.namelist() if name.startswith('include/')))
            with archive.open(f'jniLibs/{args.abi}/libpython3.11.so') as lib:
                (prefix / 'lib').mkdir()
                with (prefix / 'lib/libpython3.11.so').open('wb') as dest:
                    shutil.copyfileobj(lib, dest)

        generated = work / 'cython'
        generated.mkdir()
        for unit in ('java/chaquopy.pyx', 'chaquopy_java.pyx'):
            source = args.source.resolve() / 'src/main/python' / unit
            dest = generated / (source.stem + '.c')
            subprocess.run([sys.executable, '-m', 'cython', '-Wextra', '-Werror', source.name,
                            '-I', generated, '-o', dest], cwd=source.parent, check=True)
            # Match the runtime fork's Cython task: export JNI symbols and skip the code cache.
            text = re.sub(r'^__PYX_EXTERN_C (\w+)', r'__PYX_EXTERN_C JNIEXPORT \1 JNICALL',
                          dest.read_text(encoding='utf-8'), flags=re.MULTILINE)
            dest.write_text(text.replace('__pyx_insert_code_object(c_line', '// __pyx_insert_code_object(c_line'), encoding='utf-8')

        cmake_build = work / 'cmake'
        prefix_map = work / 'prefix-map.cmake'
        prefix_map.write_text(f'add_compile_options("-ffile-prefix-map={generated.as_posix()}/=")\n', encoding='utf-8')
        subprocess.run([args.cmake, '-S', args.source, '-B', cmake_build, '-G', 'Ninja',
                        f'-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}', f'-DCMAKE_PROJECT_INCLUDE={prefix_map.as_posix()}',
                        '-DCMAKE_BUILD_TYPE=Release', f'-DCHAQUOPY_SRC_DIR={generated.as_posix()}',
                        f'-DCMAKE_TOOLCHAIN_FILE={(args.ndk / "build/cmake/android.toolchain.cmake").as_posix()}',
                        f'-DANDROID_ABI={args.abi}', '-DANDROID_NATIVE_API_LEVEL=24',
                        '-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON', '-DCHAQUOPY_PYTHON_VERSION=3.11',
                        f'-DCHAQUOPY_INCLUDE_PYTHON={(prefix / "include").as_posix()}',
                        f'-DCHAQUOPY_LIB_DIRS={(prefix / "lib").as_posix()}', '-DCHAQUOPY_PY_SUFFIX=.so'], check=True)
        subprocess.run([args.cmake, '--build', cmake_build, '--parallel', '2'], check=True)
        out.mkdir(exist_ok=True)
        for name in ('chaquopy.so', 'libchaquopy_java.so'):
            shutil.copyfile(cmake_build / name, out / name)


if __name__ == '__main__':
    main()
