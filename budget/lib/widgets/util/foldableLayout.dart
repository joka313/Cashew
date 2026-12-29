import 'dart:math';
import 'dart:ui' as ui;

import 'package:budget/main.dart';
import 'package:budget/struct/foldableMetrics.dart';
import 'package:budget/struct/settings.dart';
import 'package:budget/widgets/navigationSidebar.dart';
import 'package:flutter/material.dart';

/// Session-only state for expanding/collapsing the rail on medium screens
/// (such as Oppo Find N3 unfolded) without overwriting the desktop preference.
bool mediumNavigationSidebarExpanded = false;

List<FoldFeatureRect> getFoldFeatureRects(BuildContext context) {
  final List<ui.DisplayFeature> features =
      MediaQuery.displayFeaturesOf(context);
  return features.map((ui.DisplayFeature f) {
    final bool isFoldOrHinge = f.type == ui.DisplayFeatureType.fold ||
        f.type == ui.DisplayFeatureType.hinge;
    final bool isSeparating = f.type == ui.DisplayFeatureType.hinge ||
        (f.type == ui.DisplayFeatureType.fold &&
            f.state == ui.DisplayFeatureState.postureHalfOpened);
    return FoldFeatureRect(
      left: f.bounds.left,
      top: f.bounds.top,
      width: f.bounds.width,
      height: f.bounds.height,
      isSeparating: isSeparating,
      isFoldOrHinge: isFoldOrHinge,
    );
  }).toList();
}

AppWindowSizeClass getWindowSizeClass(BuildContext context) {
  return computeWindowSizeClass(MediaQuery.sizeOf(context).width);
}

FoldFeatureRect? getActiveFoldFeatureRect(BuildContext context) {
  return findActiveFoldFeature(getFoldFeatureRects(context));
}

FoldablePosture getFoldablePosture(BuildContext context) {
  return computeFoldablePosture(getFoldFeatureRects(context));
}

bool isFoldableUnfolded(BuildContext context) {
  final Size size = MediaQuery.sizeOf(context);
  return computeIsFoldableUnfolded(
    width: size.width,
    height: size.height,
    features: getFoldFeatureRects(context),
  );
}

bool isNavigationSidebarExpanded(BuildContext context) {
  return computeIsSidebarExpanded(
    width: MediaQuery.sizeOf(context).width,
    mediumExpanded: mediumNavigationSidebarExpanded,
    desktopExpanded: appStateSettings["expandedNavigationSidebar"] == true,
  );
}

void toggleNavigationSidebarExpanded(BuildContext context) {
  if (getWindowSizeClass(context) == AppWindowSizeClass.medium) {
    mediumNavigationSidebarExpanded = !mediumNavigationSidebarExpanded;
    appStateKey.currentState?.refreshAppState();
  } else {
    updateSettings(
      "expandedNavigationSidebar",
      !(appStateSettings["expandedNavigationSidebar"] == true),
      updateGlobalState: true,
    );
  }
}

void collapseMediumSidebarIfNeeded(BuildContext context) {
  if (getWindowSizeClass(context) != AppWindowSizeClass.expanded &&
      mediumNavigationSidebarExpanded) {
    mediumNavigationSidebarExpanded = false;
    appStateKey.currentState?.refreshAppState();
  }
}

void resetMediumSidebarExpanded() {
  mediumNavigationSidebarExpanded = false;
}

class FoldableTwoPane extends StatelessWidget {
  const FoldableTwoPane({
    required this.startPane,
    required this.endPane,
    this.defaultGap = 8.0,
    this.allowTabletopSplit = false,
    this.topOffset = 0.0,
    this.maxPaneWidth,
    this.rowCrossAxisAlignment = CrossAxisAlignment.start,
    super.key,
  });

  final Widget startPane;
  final Widget endPane;
  final double defaultGap;
  final bool allowTabletopSplit;
  final double topOffset;
  final double? maxPaneWidth;
  final CrossAxisAlignment rowCrossAxisAlignment;

  Widget _wrapMaxWidth(Widget child) {
    if (maxPaneWidth == null) return child;
    return Center(
      child: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: maxPaneWidth!),
        child: child,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (BuildContext context, BoxConstraints constraints) {
        final FoldFeatureRect? activeFeature =
            getActiveFoldFeatureRect(context);

        if (allowTabletopSplit &&
            constraints.hasBoundedHeight &&
            activeFeature != null &&
            activeFeature.isHorizontal) {
          final TabletopSplit? tabletopSplit = computeTabletopSplit(
            availableHeight: constraints.maxHeight,
            topOffset: topOffset,
            defaultGap: max(defaultGap, 12.0),
            horizontalHinge: activeFeature,
          );
          if (tabletopSplit != null) {
            return Column(
              children: [
                SizedBox(
                  height: tabletopSplit.topHeight,
                  child: startPane,
                ),
                SizedBox(height: tabletopSplit.gap),
                Expanded(child: endPane),
              ],
            );
          }
        }

        final double sidebarWidth = getWidthNavigationSidebar(context);
        final TwoPaneSplit? verticalSplit = computeTwoPaneSplit(
          availableWidth: constraints.maxWidth,
          sidebarWidth: sidebarWidth,
          defaultGap: max(defaultGap, 12.0),
          verticalHinge: activeFeature,
        );

        if (verticalSplit != null) {
          final bool isRtl = Directionality.of(context) == TextDirection.rtl;
          final double firstWidth =
              isRtl ? verticalSplit.endWidth : verticalSplit.startWidth;
          final double secondWidth =
              isRtl ? verticalSplit.startWidth : verticalSplit.endWidth;
          return Row(
            crossAxisAlignment: rowCrossAxisAlignment,
            children: [
              SizedBox(
                width: firstWidth,
                child: _wrapMaxWidth(startPane),
              ),
              SizedBox(width: verticalSplit.gap),
              SizedBox(
                width: secondWidth,
                child: _wrapMaxWidth(endPane),
              ),
            ],
          );
        }

        return Row(
          crossAxisAlignment: rowCrossAxisAlignment,
          children: [
            Expanded(child: _wrapMaxWidth(startPane)),
            SizedBox(width: defaultGap),
            Expanded(child: _wrapMaxWidth(endPane)),
          ],
        );
      },
    );
  }
}
