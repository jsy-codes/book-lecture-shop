package com.jsy_codes.book_lecture_shop.controller;



import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.dto.BookPostDto;
import com.jsy_codes.book_lecture_shop.dto.CourseDto;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.service.*;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.List;


@Controller
@RequiredArgsConstructor
@RequestMapping("author/courses")
public class AuthorCourseController {

    private final CourseService courseService;
    private final CourseEpisodeService episodeService;
    private final ItemService itemService;
    private final BookService bookService;



    @GetMapping("/new")
    public String createForm(Model model, @AuthenticationPrincipal CustomUserDetails user) {

        List<Book> books = bookService.findByAuthorId(user.getUserId());
        model.addAttribute("books", books);
        return "course/author-course-form";
    }

    @PostMapping("/new")
    public String createCourse(@AuthenticationPrincipal CustomUserDetails user,
                               @ModelAttribute CourseDto dto
                               ) {
        Course course = courseService.createCourseWithOwnBooks(
                user.getUser(),
                dto.getTitle(),
                dto.getSubtitle(),
                dto.getDescription(),
                dto.getCategory(),
                dto.getBookIds()
        );
        return "redirect:/author/courses/" + course.getId();
    }

    @GetMapping("/{courseId}")
    public String editCourse(@PathVariable Long courseId, Model model,
                             @AuthenticationPrincipal CustomUserDetails user) {
        model.addAttribute("course", courseService.getOwnedCourse(courseId, user.getUserId()));
        model.addAttribute("episodes", episodeService.getEpisodes(courseId));
        return "course/author-course-edit";
    }

    @PostMapping("/{courseId}/episodes")
    public String addEpisode(@PathVariable Long courseId,
                             @AuthenticationPrincipal CustomUserDetails user,
                             @RequestParam String title,
                             @RequestParam int order,
                             @RequestParam String youtubeUrl) {

        episodeService.addEpisode(courseId, user.getUserId(), title, order, youtubeUrl);
        return "redirect:/author/courses/" + courseId;
    }

    @PostMapping("/{courseId}/publish")
    public String publishCourse(@PathVariable Long courseId,
                                @AuthenticationPrincipal CustomUserDetails user) {
        courseService.publish(courseId, user.getUserId());
        return "redirect:/author/courses/" + courseId;
    }
}
