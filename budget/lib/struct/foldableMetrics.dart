import 'dart:math';

const double kCompactMaxWidth = 600.0;
const double kExpandedMinWidth = 1000.0;
const double kNavigationRailWidth = 72.0;
const double kMediumExpandedSidebarMaxWidth = 230.0;
const double kDesktopExpandedSidebarMaxWidth = 270.0;
const double kDoubleColumnMinContentWidth = 600.0;
const double kDoubleColumnMinHeight = 480.0;
const double kDesktopArrowsMinHorizontalPadding = 64.0;

enum AppWindowSizeClass { compact, medium, expanded }

enum FoldablePosture { flat, book, tabletop }

class FoldFeatureRect {
  const FoldFeatureRect({
    required this.left,
    required this.top,
    required this.width,
    required this.height,
    required this.isSeparating,
    required this.isFoldOrHinge,
  });

  final double left;
  final double top;
  final double width;
  final double height;
  final bool isSeparating;
  final bool isFoldOrHinge;

  double get right => left + width;
  double get bottom => top + height;
  bool get isVertical => height >= width;
  bool get isHorizontal => width > height;
}

class TwoPaneSplit {
  const TwoPaneSplit({
    required this.startWidth,
    required this.gap,
    required this.endWidth,
  });

  final double startWidth;
  final double gap;
  final double endWidth;
}

class TabletopSplit {
  const TabletopSplit({
    required this.topHeight,
    required this.gap,
  });

  final double topHeight;
  final double gap;
}

AppWindowSizeClass computeWindowSizeClass(double width) {
  if (width < kCompactMaxWidth) return AppWindowSizeClass.compact;
  if (width < kExpandedMinWidth) return AppWindowSizeClass.medium;
  return AppWindowSizeClass.expanded;
}

FoldFeatureRect? findActiveFoldFeature(List<FoldFeatureRect> features) {
  for (final FoldFeatureRect feature in features) {
    if (feature.isSeparating) return feature;
  }
  return null;
}

FoldablePosture computeFoldablePosture(List<FoldFeatureRect> features) {
  final FoldFeatureRect? active = findActiveFoldFeature(features);
  if (active == null) return FoldablePosture.flat;
  return active.isVertical ? FoldablePosture.book : FoldablePosture.tabletop;
}

bool computeIsFoldableUnfolded({
  required double width,
  required double height,
  List<FoldFeatureRect> features = const [],
}) {
  if (width >= kCompactMaxWidth && features.any((f) => f.isFoldOrHinge)) {
    return true;
  }
  return width >= kCompactMaxWidth &&
      width < kExpandedMinWidth &&
      height >= 520.0;
}

bool computeIsSidebarExpanded({
  required double width,
  required bool mediumExpanded,
  required bool desktopExpanded,
}) {
  if (width < kCompactMaxWidth) return false;
  if (width < kExpandedMinWidth) return mediumExpanded;
  return desktopExpanded;
}

double computeSidebarWidth({
  required double width,
  required double leftPadding,
  required bool mediumExpanded,
  required bool desktopExpanded,
}) {
  if (width < kCompactMaxWidth) return 0;
  final bool expanded = computeIsSidebarExpanded(
    width: width,
    mediumExpanded: mediumExpanded,
    desktopExpanded: desktopExpanded,
  );
  if (!expanded) {
    return kNavigationRailWidth + leftPadding;
  }
  final double maxW = width < kExpandedMinWidth
      ? kMediumExpandedSidebarMaxWidth
      : kDesktopExpandedSidebarMaxWidth;
  return min(width * 0.3, maxW) + leftPadding;
}

bool computeEnableDoubleColumn({
  required double width,
  required double height,
  required double sidebarWidth,
}) {
  final double contentWidth = width - sidebarWidth;
  return contentWidth >= kDoubleColumnMinContentWidth &&
      height >= kDoubleColumnMinHeight;
}

double computeHorizontalPaddingConstrained({
  required double totalWidth,
  required double sidebarWidth,
  double? customWidthToCalculateOn,
}) {
  final double availableWidth =
      customWidthToCalculateOn ?? (totalWidth - sidebarWidth);
  if (availableWidth < 550) return 0;
  final double maxContentWidth = availableWidth <= 840 ? 680 : 760;
  final double padding = (availableWidth - maxContentWidth) / 2;
  return padding > 0 ? padding : 0;
}

double computeBottomSheetMaxWidth({
  required double totalWidth,
  required double sidebarWidth,
  required bool isFoldableUnfolded,
}) {
  final double availableWidth = max(0.0, totalWidth - sidebarWidth);
  final double cap = isFoldableUnfolded ? 560.0 : 650.0;
  return availableWidth > cap ? cap : availableWidth;
}

double computeTabletopSheetSnapFraction({
  required double totalHeight,
  required FoldFeatureRect horizontalHinge,
}) {
  if (totalHeight <= 0) return 0.6;
  final double lowerHeight = totalHeight - horizontalHinge.bottom;
  return (lowerHeight / totalHeight).clamp(0.42, 0.65);
}

TwoPaneSplit? computeTwoPaneSplit({
  required double availableWidth,
  required double sidebarWidth,
  double defaultGap = 12.0,
  FoldFeatureRect? verticalHinge,
}) {
  if (verticalHinge == null || !verticalHinge.isVertical || availableWidth <= 0) {
    return null;
  }
  final double localStart = verticalHinge.left - sidebarWidth;
  final double localEnd = verticalHinge.right - sidebarWidth;
  final double gap = max(defaultGap, verticalHinge.width + 8.0);
  final double hingeCenter = (localStart + localEnd) / 2;
  final double startW = hingeCenter - gap / 2;
  final double endW = availableWidth - hingeCenter - gap / 2;
  if (startW < 220.0 || endW < 220.0) return null;
  return TwoPaneSplit(startWidth: startW, gap: gap, endWidth: endW);
}

TabletopSplit? computeTabletopSplit({
  required double availableHeight,
  required double topOffset,
  double defaultGap = 12.0,
  FoldFeatureRect? horizontalHinge,
}) {
  if (horizontalHinge == null ||
      !horizontalHinge.isHorizontal ||
      availableHeight <= 0) {
    return null;
  }
  final double localTop = horizontalHinge.top - topOffset;
  final double localBottom = horizontalHinge.bottom - topOffset;
  final double gap = max(defaultGap, horizontalHinge.height + 8.0);
  final double hingeCenter = (localTop + localBottom) / 2;
  final double topH = hingeCenter - gap / 2;
  final double bottomH = availableHeight - hingeCenter - gap / 2;
  if (topH < 180.0 || bottomH < 180.0) return null;
  return TabletopSplit(topHeight: topH, gap: gap);
}

double computeAdaptiveCardWidth({
  required double containerWidth,
  required double maxCardWidth,
  double minCardWidth = 250.0,
  double horizontalPadding = 20.0,
  double itemSpacing = 10.0,
}) {
  final double usable = max(0.0, containerWidth - horizontalPadding);
  if (usable < 520) {
    return max(minCardWidth, usable - 24.0).clamp(minCardWidth, maxCardWidth);
  }
  if (usable < 960) {
    return ((usable - itemSpacing) / 2).clamp(minCardWidth, maxCardWidth);
  }
  return maxCardWidth;
}

double computePieChartSize({
  required double availableWidth,
  required bool enableDoubleColumn,
  required bool disableLarge,
}) {
  if (!enableDoubleColumn || disableLarge) {
    return min(200.0, max(140.0, availableWidth - 24.0));
  }
  if (availableWidth >= 420.0) return 300.0;
  return (availableWidth - 70.0).clamp(190.0, 250.0);
}
