package app.organicmaps.widget.placepage;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.AttrRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import app.organicmaps.R;
import app.organicmaps.downloader.DownloaderStatusIcon;
import app.organicmaps.downloader.MapManagerHelper;
import app.organicmaps.sdk.downloader.CountryItem;
import app.organicmaps.sdk.downloader.MapManager;
import app.organicmaps.sdk.routing.RoutingController;
import app.organicmaps.sdk.util.concurrency.UiThread;
import app.organicmaps.util.Graphics;
import app.organicmaps.util.ThemeUtils;
import app.organicmaps.util.WindowInsetUtils.PaddingInsetsListener;
import app.organicmaps.util.bottomsheet.MenuBottomSheetFragment;
import java.util.ArrayList;
import java.util.List;

public final class PlacePageButtons extends Fragment implements Observer<List<PlacePageButtons.ButtonType>>
{
  public static final String PLACEPAGE_MORE_MENU_ID = "PLACEPAGE_MORE_MENU_BOTTOM_SHEET";
  private int mMaxButtons;

  private PlacePageButtonClickListener mItemListener;
  private ViewGroup mButtonsContainer;
  private PlacePageViewModel mViewModel;

  private DownloaderStatusIcon mDownloadIcon;
  @Nullable
  private CountryItem mDownloadCountry;
  private int mStorageCallbackSlot;
  private final MapManager.StorageCallback mStorageCallback = new MapManager.StorageCallback() {
    @Override
    public void onStatusChanged(List<MapManager.StorageCallbackData> data)
    {
      if (mDownloadCountry == null)
        return;

      for (MapManager.StorageCallbackData item : data)
        if (mDownloadCountry.id.equals(item.countryId))
        {
          mDownloadCountry.update();
          refreshDownloadButton();
          return;
        }
    }

    @Override
    public void onProgress(String countryId, MapManager.Progress progress)
    {
      if (progress.getTotalBytes() == 0)
        return;

      if (mDownloadCountry != null && mDownloadCountry.id.equals(countryId))
      {
        mDownloadCountry.updateProgress(progress);
        refreshDownloadButton();
      }
    }
  };

  @Nullable
  @Override
  public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                           @Nullable Bundle savedInstanceState)
  {
    mViewModel = new ViewModelProvider(requireActivity()).get(PlacePageViewModel.class);
    return inflater.inflate(R.layout.pp_buttons_fragment, container, false);
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState)
  {
    super.onViewCreated(view, savedInstanceState);
    mButtonsContainer = view.findViewById(R.id.container);
    // Only bottom padding is required for the place-page buttons row.
    ViewCompat.setOnApplyWindowInsetsListener(
        view, PaddingInsetsListener.onlyBottom(WindowInsetsCompat.Type.systemBars()
                                               | WindowInsetsCompat.Type.displayCutout()));
    mMaxButtons = getResources().getInteger(R.integer.pp_buttons_max);

    Fragment parentFragment = getParentFragment();
    mItemListener = (PlacePageButtonClickListener) parentFragment;

    createButtons(mViewModel.getCurrentButtons().getValue());
  }

  @Override
  public void onStart()
  {
    super.onStart();
    mViewModel.getCurrentButtons().observe(requireActivity(), this);
  }

  @Override
  public void onStop()
  {
    super.onStop();
    mViewModel.getCurrentButtons().removeObserver(this);
    bindDownloadCountry(null);
  }

  private @NonNull List<PlacePageButton> collectButtons(List<PlacePageButtons.ButtonType> items)
  {
    List<PlacePageButton> res = new ArrayList<>();
    final int maxButtons = getMaxButtons(items, mMaxButtons);
    int count = items.size();
    if (items.size() > maxButtons)
      count = maxButtons - 1;

    for (int i = 0; i < count; i++)
      res.add(PlacePageButtonFactory.createButton(items.get(i), requireContext()));

    if (items.size() > maxButtons)
      res.add(PlacePageButtonFactory.createButton(ButtonType.MORE, requireContext()));
    return res;
  }

  private void showMoreBottomSheet()
  {
    MenuBottomSheetFragment.newInstance(PLACEPAGE_MORE_MENU_ID)
        .show(getParentFragmentManager(), PLACEPAGE_MORE_MENU_ID);
  }

  private void createButtons(@Nullable List<ButtonType> buttons)
  {
    if (buttons == null)
      return;
    final boolean hasDownload = buttons.contains(ButtonType.DOWNLOAD);
    final CountryItem downloadCountry = hasDownload ? getDownloadableCountry() : null;
    if (hasDownload && downloadCountry == null)
    {
      mItemListener.onDownloadButtonGone();
      return;
    }
    final boolean needsStart = needsStart(RoutingController.get());
    List<PlacePageButton> shownButtons = collectButtons(buttons);
    mButtonsContainer.removeAllViews();
    for (PlacePageButton button : shownButtons)
      mButtonsContainer.addView(createButton(button, isPrimary(button.getType(), buttons, needsStart)));
    bindDownloadCountry(downloadCountry);
  }

  private static boolean isDownloadAvailable(int status)
  {
    return switch (status)
    {
      case CountryItem.STATUS_DOWNLOADABLE, CountryItem.STATUS_ENQUEUED, CountryItem.STATUS_FAILED,
          CountryItem.STATUS_PARTLY, CountryItem.STATUS_PROGRESS, CountryItem.STATUS_APPLYING ->
        true;
      default -> false;
    };
  }

  @Nullable
  static CountryItem getDownloadableCountry()
  {
    final String countryId = MapManager.nativeGetSelectedCountry();
    if (countryId == null || RoutingController.get().isNavigating())
      return null;
    final CountryItem country = CountryItem.fill(countryId);
    return isDownloadAvailable(country.status) ? country : null;
  }

  private void bindDownloadCountry(@Nullable CountryItem country)
  {
    mDownloadCountry = country;
    if (country == null)
    {
      mViewModel.setDownloadCountry(null);
      if (mStorageCallbackSlot != 0)
      {
        MapManager.nativeUnsubscribe(mStorageCallbackSlot);
        mStorageCallbackSlot = 0;
      }
      return;
    }
    if (mStorageCallbackSlot == 0)
      mStorageCallbackSlot = MapManager.nativeSubscribe(mStorageCallback);
    refreshDownloadButton();
  }

  private void refreshDownloadButton()
  {
    final CountryItem country = mDownloadCountry;
    if (isDownloadAvailable(country.status))
    {
      mDownloadIcon.update(country);
      mViewModel.setDownloadCountry(country);
      return;
    }
    UiThread.runLater(() -> {
      if (mDownloadCountry == country)
        mItemListener.onDownloadButtonGone();
    });
  }

  private void onDownloadClick()
  {
    final CountryItem country = mDownloadCountry;
    switch (country.status)
    {
    case CountryItem.STATUS_PROGRESS, CountryItem.STATUS_ENQUEUED, CountryItem.STATUS_APPLYING ->
      MapManager.cancel(country.id);
    default -> MapManagerHelper.warn3gAndDownload(requireActivity(), country.id, null);
    }
  }

  // A followed track has no route marks: its missing start point is not a step left to plan.
  @VisibleForTesting
  static boolean needsStart(@NonNull RoutingController routing)
  {
    return routing.isPlanning() && !routing.isFollowingTrack() && routing.getStartPoint() == null;
  }

  // A track page or a page with Download fits five actions like the iOS bar.
  static int getMaxButtons(@NonNull List<ButtonType> buttons, int defaultMax)
  {
    return buttons.contains(ButtonType.TRACK_NAVIGATE) || buttons.contains(ButtonType.DOWNLOAD) ? defaultMax + 1
                                                                                                : defaultMax;
  }

  // The track actions in the iOS bar order. Navigate never falls into More: with it the bar fits
  // defaultMax + 1 actions (see getMaxButtons()), so index defaultMax - 1 is its last slot ahead of More.
  static void addTrackButtons(@NonNull List<ButtonType> buttons, int defaultMax, boolean stopAllowed,
                              boolean canNavigate)
  {
    buttons.add(ButtonType.ROUTE_FROM);
    if (stopAllowed)
      buttons.add(ButtonType.ROUTE_ADD);
    buttons.add(ButtonType.BOOKMARK_SAVE);
    buttons.add(ButtonType.ROUTE_TO);
    if (canNavigate)
      buttons.add(Math.min(buttons.size(), defaultMax - 1), ButtonType.TRACK_NAVIGATE);
    buttons.add(ButtonType.TRACK_DELETE);
  }

  @VisibleForTesting
  static boolean isPrimary(@NonNull ButtonType type, @NonNull List<ButtonType> buttons, boolean needsStart)
  {
    if (buttons.contains(ButtonType.DOWNLOAD))
      return type == ButtonType.DOWNLOAD;
    if (buttons.contains(ButtonType.TRACK_NAVIGATE))
      return type == ButtonType.TRACK_NAVIGATE;
    return switch (type)
    {
      case ROUTE_ADD, ROUTE_APPEND, ROUTE_REPLACE -> true;
      case ROUTE_FROM -> needsStart;
      case ROUTE_TO -> !needsStart && !buttons.contains(ButtonType.ROUTE_ADD);
      default -> false;
    };
  }

  private View createButton(@NonNull final PlacePageButton current, boolean isPrimary)
  {
    final Context context = requireContext();
    final boolean isDownload = current.getType() == ButtonType.DOWNLOAD;
    LayoutInflater inflater = LayoutInflater.from(context);
    View parent = inflater.inflate(isDownload ? R.layout.place_page_button_download : R.layout.place_page_button,
                                   mButtonsContainer, false);

    TextView title = parent.findViewById(R.id.title);

    title.setText(current.getTitle());
    @AttrRes
    final int tint;
    if (isPrimary)
      tint = androidx.appcompat.R.attr.colorAccent;
    else if (current.getType() == ButtonType.BOOKMARK_DELETE)
      tint = R.attr.iconTintActive;
    else
      tint = R.attr.iconTint;
    if (isDownload)
      mDownloadIcon = createDownloadIcon(parent.findViewById(R.id.downloader_status_frame), current.getIcon(), tint);
    else
    {
      ImageView icon = parent.findViewById(R.id.icon);
      icon.setImageDrawable(Graphics.tint(context, current.getIcon(), tint));
    }
    if (isPrimary)
      title.setTextColor(ThemeUtils.getColor(context, tint));
    parent.setOnClickListener((view) -> {
      if (current.getType() == ButtonType.MORE)
        showMoreBottomSheet();
      else if (isDownload)
        onDownloadClick();
      else
        mItemListener.onPlacePageButtonClick(current.getType());
    });
    return parent;
  }

  @NonNull
  private static DownloaderStatusIcon createDownloadIcon(@NonNull View frame, @DrawableRes int icon, @AttrRes int tint)
  {
    return new DownloaderStatusIcon(frame) {
      @Override
      protected void updateIcon(CountryItem country)
      {
        if (country.status == CountryItem.STATUS_FAILED)
          mIcon.setImageResource(R.drawable.downloader_failed);
        else
          mIcon.setImageDrawable(Graphics.tint(mIcon.getContext(), icon, tint));
      }
    };
  }

  @Override
  public void onChanged(List<ButtonType> buttonTypes)
  {
    createButtons(buttonTypes);
  }

  public enum ButtonType
  {
    BACK,
    BOOKMARK_SAVE,
    BOOKMARK_DELETE,
    TRACK_NAVIGATE,
    TRACK_DELETE,
    ROUTE_FROM,
    ROUTE_TO,
    ROUTE_REPLACE,
    ROUTE_ADD,
    ROUTE_APPEND,
    ROUTE_REMOVE,
    ROUTE_AVOID_TOLL,
    ROUTE_AVOID_FERRY,
    ROUTE_AVOID_UNPAVED,
    ROUTE_AVOID_STEPS,
    ROUTE_AVOID_DIFFICULT_TRAILS,
    TRACK_RECORDING_SAVE,
    TRACK_RECORDING_DELETE,
    DOWNLOAD,
    MORE
  }

  public interface PlacePageButtonClickListener
  {
    void onPlacePageButtonClick(ButtonType item);

    void onDownloadButtonGone();
  }
}
