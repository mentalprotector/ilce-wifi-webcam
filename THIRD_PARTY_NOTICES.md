# Third-party notices

## vCamService

The Windows Media Foundation interop, virtual media source, and shared-frame transport in this project adapt [Josh Luedeman's vCamService v1.0.0, commit 8510fef05302d8acc6b92bb333490dcd3d59b964](https://github.com/JoshLuedeman/vCamService/tree/v1.0.0). Its [tagged README](https://github.com/JoshLuedeman/vCamService/blob/v1.0.0/README.md#-license) declares the MIT license. The pinned tag does not contain a separate LICENSE file. The Windows application in this project does not install or rely on vCamService.

## DirectNCore

The Windows release includes [DirectNCore 1.18.0](https://www.nuget.org/packages/DirectNCore/1.18.0) by Simon Mourier. Its NuGet package declares MIT.

The MIT permission and disclaimer for these components follow. These notices do not grant rights to the Sony firmware, Sony SDK, or any separate project.

> Permission is hereby granted, free of charge, to any person obtaining a copy
> of this software and associated documentation files (the “Software”), to deal
> in the Software without restriction, including without limitation the rights
> to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
> copies of the Software, and to permit persons to whom the Software is
> furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all
> copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED “AS IS”, WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
> IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
> FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
> AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
> LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
> OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
> SOFTWARE.

## Other dependencies and references

The Windows binaries use [Microsoft .NET](https://github.com/dotnet/runtime) and the [Windows SDK projections](https://github.com/microsoft/CsWinRT). The Windows Desktop Runtime is a separate installation. The Android package uses interfaces that are already available on compatible Sony cameras; it does not redistribute Sony firmware or Sony SDK files.

[PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) and [OpenMemories: Tweak](https://github.com/ma1co/OpenMemories-Tweak) are separate projects, not bundled. [GhostBuffer](https://github.com/CaskLabs/GhostBuffer) and [Sony Remote Reboot](https://github.com/Oein/sony-remote-reboot) provided technical references for Sony preview and app lifecycle behavior.
