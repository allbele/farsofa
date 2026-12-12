// SPDX-License-Identifier: AGPL-3.0-only

#ifndef FARSOFA_AMBIENT_LIGHT_H
#define FARSOFA_AMBIENT_LIGHT_H

#include <GLES3/gl3.h>

#define XR_USE_PLATFORM_ANDROID
#define XR_USE_GRAPHICS_API_OPENGL_ES
#include <EGL/egl.h>
#include <jni.h>
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>

#include <vector>

/**
 * A thin dark frame around the screen and, past it, the colours of the picture's edges thrown
 * outwards and fading, like a television with lights behind it.
 *
 * It is a layer of its own that sits behind the video and is larger than it by [MARGIN] of the
 * screen's width on every side. The middle, where the video covers it, is the frame's colour.
 * The picture is read from the texture the decoder fills, so this only exists where the app draws
 * the video itself (see smooth_video.h).
 *
 * Everything here belongs to the thread that owns the session's GL context.
 */
class AmbientLight
{
	public:
		/** How far the layer reaches past the screen on each side, as a share of the screen's width. */
		static constexpr float MARGIN = 0.32f;

		/** [aspect] is the video's width over its height. Returns false, with nothing left behind, on failure. */
		bool Create(XrSession session, float aspect);
		void Destroy();

		/**
		 * Draws the layer for the picture now in [video] (the decoder's texture), which [transform]
		 * maps as the decoder says. [hdr] when that picture is the console's HDR one; [room] when
		 * the player's room shows behind the screen, where the light is kept far weaker.
		 */
		void Render(GLuint video, const float *transform, bool hdr, bool room);

		XrSwapchain Swapchain() const { return swapchain_; }
		int Width() const { return width_; }
		int Height() const { return height_; }

	private:
		// The picture shrunk to a handful of colours, each the average of its neighbourhood and of
		// the last moments, so the light neither flickers with detail nor jumps with every frame.
		static const int SMALL_WIDTH = 48;
		static const int SMALL_HEIGHT = 27;

		float aspect_ = 16.0f / 9.0f;
		int width_ = 0;
		int height_ = 0;
		XrSwapchain swapchain_ = XR_NULL_HANDLE;
		std::vector<GLuint> images_;
		GLenum format_ = 0;
		GLuint small_[2] = {0, 0};
		int small_newest_ = 0;
		bool small_filled_ = false;
		GLuint framebuffer_ = 0;
		GLuint vertex_array_ = 0;
		GLuint shrink_program_ = 0;
		GLint shrink_transform_ = -1;
		GLint shrink_keep_ = -1;
		GLint shrink_hdr_ = -1;
		GLuint light_program_ = 0;
		GLint light_margin_ = -1;
		GLint light_tall_ = -1;
		GLint light_linearise_ = -1;
		GLint light_room_ = -1;
};

#endif
