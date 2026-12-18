use std::rc::Rc;

use ardia_theme::tokens::radius;
use gpui::{
    AnyElement, App, ElementId, IntoElement, KeyDownEvent, MouseButton, ParentElement, Pixels,
    Point, RenderOnce, SharedString, Styled, Window, div, prelude::*,
};

use crate::look::Palette;
use crate::primitives::a11y::Accessible;
use crate::primitives::controls::{
    IconButton, ROW_GLYPH, focus_ring, keyboard_focus, presses_focused_button,
};
use crate::primitives::icons::Icon;

type OpenRowMenu = Rc<dyn Fn(Point<Pixels>, &mut Window, &mut App)>;

#[derive(IntoElement)]
struct RowMoreButton {
    id: SharedString,
    group: SharedString,
    selected: bool,
    p: Palette,
    on_open: OpenRowMenu,
}

impl RenderOnce for RowMoreButton {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let focus_id = ElementId::Name(SharedString::from(format!(
            "bookmark-more-focus:{}",
            self.id
        )));
        let button_id = ElementId::Name(SharedString::from(format!("bookmark-more:{}", self.id)));
        let focus = keyboard_focus(&focus_id, true, window, cx);
        let focused = focus.is_focused(window);
        let click_open = Rc::clone(&self.on_open);
        let key_open = self.on_open;
        div()
            .id(focus_id)
            .track_focus(&focus)
            .a11y_button("More actions")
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
            .opacity(0.)
            .when(self.selected || focused, |style| style.opacity(1.))
            .group_hover(self.group, |style| style.opacity(1.))
            .child(
                IconButton::new(button_id, Icon::Ellipsis, &self.p)
                    .size(ardia_theme::tokens::icon_button::L)
                    .glyph(ROW_GLYPH)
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
    id: SharedString,
    group: SharedString,
    selected: bool,
    p: Palette,
    on_open: impl Fn(Point<Pixels>, &mut Window, &mut App) + 'static,
) -> AnyElement {
    RowMoreButton {
        id,
        group,
        selected,
        p,
        on_open: Rc::new(on_open),
    }
    .into_any_element()
}
