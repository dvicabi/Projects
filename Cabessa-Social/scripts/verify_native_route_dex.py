#!/usr/bin/env python3
"""Inspect emitted isolated-route bridges in a diagnostic APK.

Requires androguard 4.1.3. This does not install, execute, sign, send, or report.
It is an additional bytecode check, not a production/device acceptance gate.
"""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
import zipfile

from release_checks import dex_class_descriptors


def verify(apk: Path) -> dict:
    from loguru import logger
    logger.remove()
    from androguard.core.dex import DEX
    wanted={
        'Lcom/feurstagram/extension/ReelRouteNative;',
        'Lcom/feurstagram/extension/ReelNativeRoutes;',
        'Lcom/feurstagram/extension/ReelRoutePermit;',
        'Lcom/instagram/urlhandlers/sharesheet/ShareSheetUrlHandlerActivity;',
        'LX/0DJq;', 'LX/00qY;'}
    found={}
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            if not name.endswith('.dex'):
                continue
            data=archive.read(name)
            selected=wanted.intersection(dex_class_descriptors(data))
            if not selected:
                continue
            dex=DEX(data)
            for cls in dex.get_classes():
                if cls.get_name() in selected:
                    if cls.get_name() in found:
                        raise ValueError('Duplicate route/native class in emitted APK')
                    found[cls.get_name()]={method.get_name(): '\n'.join(
                        ins.get_name()+' '+ins.get_output() for ins in method.get_instructions()
                    ) for method in cls.get_methods()}
    def check(value: bool, message: str) -> None:
        if not value:
            raise ValueError(message)
    check(set(found)==wanted, 'Missing emitted route/native class')
    def body(cls: str, method: str) -> str:
        return found[cls][method]
    bridge='Lcom/feurstagram/extension/ReelRouteNative;'
    direct=body(bridge,'showDirect');report=body(bridge,'showReport')
    check(all(ref in direct for ref in ('LX/03VY;->A0V','LX/0DCv;->A03',
          'LX/0DCv;->A09','LX/0Cpx;->A03','LX/0Gf7;-><init>')), 'Direct selected-Reel path missing')
    check(all(ref in report for ref in ('LX/0XKn;->A01','LX/0XQK;->A05','LX/0bdX;-><init>')),
          'Native report builder/callback missing')
    check('ClipsViewer' not in direct+report and 'ReportExternalUrlHandlerActivity' not in direct+report,
          'Unexpected native viewer/report-URL fallback in route bridge')
    check('const/4 v0, 1' in body(bridge,'ready'),'Native route capability not installed')
    for method in ('creatorName','creatorBio','creatorAvatar'):
        check('Lcom/instagram/feed/media/Media;->A3T' in body(bridge,method),
              'Creator data is not bound to selected native media')
    host=body('Lcom/instagram/urlhandlers/sharesheet/ShareSheetUrlHandlerActivity;','onCreate')
    check(host.index('ReelNativeRoutes;->prepareHost')<host.index('BaseFragmentActivity;->onCreate')
          <host.index('ReelNativeRoutes;->created')<host.index('"text"'), 'Native host interception order changed')
    check('ReelNativeRoutes;->directOnly' in body('LX/0DJq;','A02'), 'Owned auxiliary-share guard missing')
    for method in ('A08','A0D','A0E','A0G'):
        code=body('LX/00qY;',method)
        check('ReelNativeRoutes;->blocksReelViewer' in code and
              code.index('ReelNativeRoutes;->blocksReelViewer')<code.index('const-string'),
              'Owned native Clips guard missing: '+method)
    with apk.open('rb') as stream:
        digest=hashlib.file_digest(stream,'sha256').hexdigest()
    return {
        'apk_sha256':digest,
        'native_selected_reel_direct_card':True,
        'native_report_builder_and_dismiss_callback':True,
        'no_native_viewer_fallback_in_bridges':True,
        'nonce_host_interception_order':True,
        'owned_direct_auxiliary_guard':True,
        'owned_clips_entry_guards':['A08','A0D','A0E','A0G'],
        'selected_creator_metadata':True,
        'scope':'Static emitted-DEX inspection only; no signature or device-runtime assertion',
    }


def main() -> None:
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk',type=Path)
    parser.add_argument('--output',type=Path,help='Optional JSON report')
    args=parser.parse_args()
    report=json.dumps(verify(args.apk),indent=2)+'\n'
    if args.output:
        args.output.write_text(report)
    print(report,end='')


if __name__=='__main__':
    main()
