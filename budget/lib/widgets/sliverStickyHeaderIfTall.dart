import 'package:budget/struct/foldableMetrics.dart';
import 'package:budget/widgets/util/foldableLayout.dart';
import 'package:flutter/material.dart';
import 'package:sliver_tools/sliver_tools.dart';

class SliverStickyHeaderIfTall extends StatelessWidget {
  const SliverStickyHeaderIfTall({required this.child, super.key});
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return MediaQuery.sizeOf(context).height >= 680 &&
            getFoldablePosture(context) != FoldablePosture.tabletop
        ? SliverPinnedHeader(
            child: Container(
                color: Theme.of(context).colorScheme.background, child: child))
        : SliverToBoxAdapter(child: child);
  }
}
