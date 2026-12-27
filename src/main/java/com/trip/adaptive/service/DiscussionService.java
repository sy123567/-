package com.trip.adaptive.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.trip.adaptive.domain.DiscussionPost;
import com.trip.adaptive.domain.Trip;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.exception.ResourceNotFoundException;
import com.trip.adaptive.repository.DiscussionPostRepository;
import com.trip.adaptive.repository.TripRepository;

@Service
public class DiscussionService {
  private final DiscussionPostRepository repo;
  private final TripRepository trips;
  private final TripService access;

  public DiscussionService(DiscussionPostRepository r, TripRepository t, TripService access) {
    repo = r;
    trips = t;
    this.access = access;
  }

  /** 保留纯领域单测使用的构造方式，生产 Bean 使用带访问校验的构造器。 */
  public DiscussionService(DiscussionPostRepository r, TripRepository t) {
    this(r, t, null);
  }

  public List<DiscussionPost> list(Long tripId, User viewer) {
    access.requireMember(tripId, viewer);
    return repo.findByTripIdOrderByCreatedAtDesc(tripId);
  }

  @Transactional
  public DiscussionPost create(Long tripId, User author, String body) {
    access.requireMember(tripId, author);
    Trip trip = trips.findById(tripId).orElseThrow(() -> new ResourceNotFoundException("行程不存在"));
    return repo.save(new DiscussionPost(trip, author, body.trim()));
  }

  @Transactional
  public DiscussionPost toggleLike(Long postId, User user) {
    DiscussionPost post =
        repo.findById(postId).orElseThrow(() -> new ResourceNotFoundException("讨论不存在"));
    if (access != null) {
      access.requireMember(post.getTrip().getId(), user);
    }
    if (!post.getLikedBy().add(user.getId())) {
      post.getLikedBy().remove(user.getId());
    }
    return repo.save(post);
  }
}
