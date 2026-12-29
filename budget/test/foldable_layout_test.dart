import 'package:budget/struct/foldableMetrics.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('Oppo Find N3 window classes and breakpoints', () {
    test('cover screen portrait (390x860)', () {
      const double w = 390;
      const double h = 860;
      expect(computeWindowSizeClass(w), AppWindowSizeClass.compact);
      expect(
        computeIsFoldableUnfolded(width: w, height: h),
        isFalse,
      );
      final double sidebar = computeSidebarWidth(
        width: w,
        leftPadding: 0,
        mediumExpanded: false,
        desktopExpanded: true,
      );
      expect(sidebar, 0);
      expect(
        computeEnableDoubleColumn(width: w, height: h, sidebarWidth: sidebar),
        isFalse,
      );
      expect(
        computeHorizontalPaddingConstrained(totalWidth: w, sidebarWidth: sidebar),
        0,
      );
    });

    test('cover screen landscape (828x372)', () {
      const double w = 828;
      const double h = 372;
      expect(computeWindowSizeClass(w), AppWindowSizeClass.medium);
      expect(
        computeIsFoldableUnfolded(width: w, height: h),
        isFalse,
      );
      final double sidebar = computeSidebarWidth(
        width: w,
        leftPadding: 0,
        mediumExpanded: false,
        desktopExpanded: true,
      );
      expect(sidebar, kNavigationRailWidth);
      expect(
        computeEnableDoubleColumn(width: w, height: h, sidebarWidth: sidebar),
        isFalse,
      );
    });

    test('split-screen 50/50 (378x813)', () {
      const double w = 378;
      const double h = 813;
      expect(computeWindowSizeClass(w), AppWindowSizeClass.compact);
      final double sidebar = computeSidebarWidth(
        width: w,
        leftPadding: 0,
        mediumExpanded: false,
        desktopExpanded: true,
      );
      expect(sidebar, 0);
      expect(
        computeEnableDoubleColumn(width: w, height: h, sidebarWidth: sidebar),
        isFalse,
      );
    });

    test('unfolded portrait sizes (Large 698x751, Default 756x813, Small 825x887)',
        () {
      final List<(double, double, double)> cases = [
        (698, 751, 0),
        (756, 813, 2),
        (825, 887, 36.5),
      ];
      for (final (double w, double h, double expectedPadding) in cases) {
        expect(computeWindowSizeClass(w), AppWindowSizeClass.medium);
        expect(computeIsFoldableUnfolded(width: w, height: h), isTrue);
        final double sidebar = computeSidebarWidth(
          width: w,
          leftPadding: 0,
          mediumExpanded: false,
          desktopExpanded: true,
        );
        expect(sidebar, kNavigationRailWidth);
        expect(
          computeEnableDoubleColumn(width: w, height: h, sidebarWidth: sidebar),
          isTrue,
        );
        final double padding = computeHorizontalPaddingConstrained(
          totalWidth: w,
          sidebarWidth: sidebar,
        );
        expect(padding, closeTo(expectedPadding, 0.01));
        expect(padding < kDesktopArrowsMinHorizontalPadding, isTrue);
        expect(
          computeBottomSheetMaxWidth(
            totalWidth: w,
            sidebarWidth: sidebar,
            isFoldableUnfolded: true,
          ),
          560.0,
        );
      }
    });

    test('unfolded landscape Default (813x756)', () {
      const double w = 813;
      const double h = 756;
      expect(computeWindowSizeClass(w), AppWindowSizeClass.medium);
      expect(computeIsFoldableUnfolded(width: w, height: h), isTrue);
      final double sidebar = computeSidebarWidth(
        width: w,
        leftPadding: 0,
        mediumExpanded: false,
        desktopExpanded: true,
      );
      expect(sidebar, kNavigationRailWidth);
      expect(
        computeEnableDoubleColumn(width: w, height: h, sidebarWidth: sidebar),
        isTrue,
      );
      expect(
        computeHorizontalPaddingConstrained(totalWidth: w, sidebarWidth: sidebar),
        closeTo(30.5, 0.01),
      );
    });

    test('medium user expands sidebar (756x813)', () {
      const double w = 756;
      const double h = 813;
      final double sidebar = computeSidebarWidth(
        width: w,
        leftPadding: 0,
        mediumExpanded: true,
        desktopExpanded: false,
      );
      expect(sidebar, closeTo(226.8, 0.01));
      expect(sidebar <= kMediumExpandedSidebarMaxWidth, isTrue);
      expect(
        computeEnableDoubleColumn(width: w, height: h, sidebarWidth: sidebar),
        isFalse,
      );
    });

    test('wide desktop (1440x900, desktopExpanded true)', () {
      const double w = 1440;
      const double h = 900;
      expect(computeWindowSizeClass(w), AppWindowSizeClass.expanded);
      expect(computeIsFoldableUnfolded(width: w, height: h), isFalse);
      final double sidebar = computeSidebarWidth(
        width: w,
        leftPadding: 0,
        mediumExpanded: false,
        desktopExpanded: true,
      );
      expect(sidebar, kDesktopExpandedSidebarMaxWidth);
      expect(
        computeEnableDoubleColumn(width: w, height: h, sidebarWidth: sidebar),
        isTrue,
      );
      final double padding = computeHorizontalPaddingConstrained(
        totalWidth: w,
        sidebarWidth: sidebar,
      );
      expect(padding, 205.0);
      expect(padding >= kDesktopArrowsMinHorizontalPadding, isTrue);
      expect(
        computeBottomSheetMaxWidth(
          totalWidth: w,
          sidebarWidth: sidebar,
          isFoldableUnfolded: false,
        ),
        650.0,
      );
    });
  });

  group('Foldable postures and hinge splits', () {
    test('book mode vertical hinge at x=378 on 756dp screen with 72dp rail', () {
      const FoldFeatureRect hinge = FoldFeatureRect(
        left: 378,
        top: 0,
        width: 0,
        height: 813,
        isSeparating: true,
        isFoldOrHinge: true,
      );
      expect(computeFoldablePosture([hinge]), FoldablePosture.book);
      expect(
        computeIsFoldableUnfolded(width: 756, height: 813, features: [hinge]),
        isTrue,
      );
      final TwoPaneSplit? split = computeTwoPaneSplit(
        availableWidth: 756 - kNavigationRailWidth,
        sidebarWidth: kNavigationRailWidth,
        verticalHinge: hinge,
      );
      expect(split, isNotNull);
      expect(split!.startWidth, closeTo(300.0, 0.01));
      expect(split.gap, closeTo(12.0, 0.01));
      expect(split.endWidth, closeTo(372.0, 0.01));
    });

    test('tabletop mode horizontal hinge at y=406 on 813dp tall screen', () {
      const FoldFeatureRect hinge = FoldFeatureRect(
        left: 0,
        top: 406,
        width: 756,
        height: 0,
        isSeparating: true,
        isFoldOrHinge: true,
      );
      expect(computeFoldablePosture([hinge]), FoldablePosture.tabletop);
      final TabletopSplit? split = computeTabletopSplit(
        availableHeight: 813 - 86,
        topOffset: 86,
        horizontalHinge: hinge,
      );
      expect(split, isNotNull);
      expect(split!.topHeight, closeTo(314.0, 0.01));
      expect(split.gap, closeTo(12.0, 0.01));
      expect(
        computeTabletopSheetSnapFraction(
          totalHeight: 813,
          horizontalHinge: hinge,
        ),
        closeTo(407 / 813, 0.001),
      );
    });
  });

  group('Adaptive cards and pie chart sizing', () {
    test('adaptive card widths avoid clipping on foldable', () {
      expect(
        computeAdaptiveCardWidth(
          containerWidth: 684,
          maxCardWidth: 500,
          minCardWidth: 280,
          horizontalPadding: 20,
          itemSpacing: 7,
        ),
        closeTo(328.5, 0.01),
      );
      expect(
        computeAdaptiveCardWidth(
          containerWidth: 330,
          maxCardWidth: 400,
          minCardWidth: 240,
          horizontalPadding: 20,
          itemSpacing: 7,
        ),
        closeTo(286.0, 0.01),
      );
    });

    test('pie chart sizing scales for phone, foldable column, and desktop', () {
      expect(
        computePieChartSize(
          availableWidth: 360,
          enableDoubleColumn: false,
          disableLarge: false,
        ),
        200.0,
      );
      expect(
        computePieChartSize(
          availableWidth: 330,
          enableDoubleColumn: true,
          disableLarge: false,
        ),
        250.0,
      );
      expect(
        computePieChartSize(
          availableWidth: 500,
          enableDoubleColumn: true,
          disableLarge: false,
        ),
        300.0,
      );
    });
  });
}
