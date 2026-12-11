# Third-party notices

## Handy and @handy-computer/models

Quenderin incorporates code from [Handy](https://github.com/cjpais/Handy) at
commit `05efc5fc180197dc0fa9d568dd9812904b723b8b` and uses
[@handy-computer/models](https://github.com/handy-computer/models) version `0.2.3`.
Both are distributed under the MIT license below. Speech models have separate
licenses shown in the model picker. Quenderin's hybrid hold/tap gesture and
speech-model idle-unload policy are independent implementations inspired by
Handy's `ShortcutActivation`/`hold_threshold_ms` and `ModelUnloadTimeout`
(`src-tauri/src/settings.rs`); no Handy source file was copied verbatim.

MIT License

Copyright (c) 2025 CJ Pais

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
