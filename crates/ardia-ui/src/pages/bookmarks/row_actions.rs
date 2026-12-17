use std::rc::Rc;
use std::sync::Arc;

use ardia_theme::tokens::radius;
use gpui::{
    AnyElement, App, ElementId, IntoElement, KeyDownEvent, MouseButton, ParentElement, Pixels,
    Point, RenderOnce, SharedString, Styled, Window, div, prelude::*,
};

use crate::host::UiHost;
use crate::look::Palette;
use crate::primitives::controls::{IconButton, focus_ring, keyboard_focus, presses_focused_button};
use crate::primitives::icons::Icon;
use crate::scale::px;

#[derive(IntoElement)]
struct RowMoreButton {
    index: usize,
    group: SharedString,
    selected: bool,
    host: Arc<dyn UiHost>,
    p: Palette,
    on_open: Rc<dyn Fn(Point<Pixels>, &mut Window, &mut App)>,
}

impl RenderOnce for RowMoreButton {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let focus_id = ElementId::from(("bookmark-more-focus", self.index));
        let focus = keyboard_focus(&focus_id, true, window, cx);
        let focused = focus.is_focused(window);
        let click_open = Rc::clone(&self.on_open);
        let key_open = self.on_open;
        div()
            .id(focus_id)
            .track_focus(&focus)
            .on_mouse_down(MouseButton::Left, |_, window, _| window.prevent_default())
            .on_key_down(move |event: &KeyDownEvent, window, cx| {
                if presses_focused_button(&event.keystroke) {
                    cx.stop_propagation();
                    let at = window
                        .focused_bounds()
                        .map_or_else(|| window.mouse_position(), |bounds| bounds.bottom_left());
                    key_open(at, window, cx);
                }
            })
            .relative()
            .flex_none()
            .rounded(px(radius::control()))
            .opacity(0.)
            .when(self.selected || focused, |style| style.opacity(1.))
            .group_hover(self.group, |style| style.opacity(1.))
            .child(
                IconButton::new(("bookmark-more", self.index), Icon::Ellipsis, &self.p)
                    .symbol(self.host, "ellipsis")
                    .tooltip("More actions", &self.p)
                    .on_click(move |_, window, cx| {
                        click_open(window.mouse_position(), window, cx);
                    }),
            )
            .when(focused, |this| {
                this.child(focus_ring(self.p.form_accent, radius::control(), false))
            })
    }
}

pub(super) fn more_button(
    index: usize,
    group: SharedString,
    selected: bool,
    host: Arc<dyn UiHost>,
    p: Palette,
    on_open: impl Fn(Point<Pixels>, &mut Window, &mut App) + 'static,
) -> AnyElement {
    RowMoreButton {
        index,
        group,
        selected,
        host,
        p,
        on_open: Rc::new(on_open),
    }
    .into_any_element()
}
